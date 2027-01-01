package app.learnbrowser.adblock

/** What a request brings. A request can fit several kinds, because the system does not tell them exactly. */
object Load {
    const val SCRIPT = 1
    const val IMAGE = 2
    const val STYLE = 4
    const val DATA = 8
    const val FRAME = 16
    const val MEDIA = 32
    const val FONT = 64
    const val OTHER = 128
    const val POPUP = 256
    /** In exceptions: everything on the page is allowed. */
    const val PAGE = 512
    /** Nothing, or only what is meant for all sites, is hidden on the page. */
    const val KEEP_ALL = 1024
    const val KEEP_GENERIC = 2048
    const val ANY = SCRIPT or IMAGE or STYLE or DATA or FRAME or MEDIA or FONT or OTHER

    /** Guesses from the address and from what the page says it accepts. */
    fun guess(url: String, accept: String?): Int {
        if (accept != null) {
            if (accept.startsWith("text/css")) return STYLE
            if (accept.startsWith("image/")) return IMAGE
            if (accept.startsWith("text/html")) return FRAME
        }
        val path = url.substringBefore('?').substringBefore('#')
        return when (path.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
            "js", "mjs" -> SCRIPT
            "css" -> STYLE
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "ico" -> IMAGE
            "mp4", "webm", "mp3", "m4a", "ogg", "m3u8", "ts" -> MEDIA or DATA
            "woff", "woff2", "ttf", "otf" -> FONT
            "json", "xml" -> DATA
            "html", "htm" -> FRAME or DATA
            else -> SCRIPT or DATA or MEDIA or OTHER
        }
    }
}

/**
 * Decides by lists in the format of Adblock Plus what a page may load and what is hidden on it. Rules that need
 * more than blocking and hiding, such as scripts for single sites, are left out. Made once by [Builder], safe for all threads.
 */
class FilterEngine private constructor(builder: Builder) {
    private val hosts: Map<String, NetRule> = builder.hosts
    private val blocks = Index(builder.blocks)
    private val exceptions = Index(builder.exceptions)
    private val simple: Set<String> = builder.simple - builder.never
    private val generic = (builder.generic - builder.never).toList()
    private val special: Map<String, List<Hide>> = builder.special
    private val shown: Map<String, Set<String>> = builder.shown
    val size = hosts.size + builder.blocks.size + builder.exceptions.size + simple.size + generic.size + special.size

    /** The number of the list that blocks this, or null. [page] is the address of the page that asks for it. */
    fun blocks(url: String, page: String, types: Int): Int? {
        val request = Request(url, page, types)
        val rule = hostRule(request) ?: blocks.find(request) ?: return null
        if (rule.isImportant) return rule.list
        return rule.list.takeIf { exceptions.find(request) == null }
    }

    /** The site asks for a new window with this address. */
    fun blocksPopup(url: String, page: String): Boolean = blocks(url, page, Load.POPUP) != null || hostRule(Request(url, page, Load.OTHER)) != null

    /** Something in the lists says that this page works only with its ads. */
    fun allowsPage(page: String) = has(page, Load.PAGE)

    private fun has(page: String, what: Int) = exceptions.find(Request(page, page, what)) != null

    /** Selectors that are always worth trying here, whatever is on the page. */
    fun hidden(page: String): List<String> {
        if (has(page, Load.KEEP_ALL)) return emptyList()
        val host = hostOf(page)
        val names = parents(host)
        val shown = shownOn(names)
        val own = names.flatMap { special[it].orEmpty() }.filter { hide -> hide.except.none { isIn(host, it) } }.map { it.selector }
        val all = if (has(page, Load.KEEP_GENERIC)) own else own + generic
        return if (shown.isEmpty()) all else all.filter { it !in shown }
    }

    /** Which of these classes (".name") and ids ("#name") belong to ads. */
    fun hidden(page: String, names: List<String>): List<String> {
        if (has(page, Load.KEEP_ALL) || has(page, Load.KEEP_GENERIC)) return emptyList()
        val shown = shownOn(parents(hostOf(page)))
        return names.filter { it in simple && it !in shown }
    }

    private fun shownOn(names: List<String>): Set<String> = names.mapNotNull { shown[it] }.fold(emptySet()) { all, more -> if (all.isEmpty()) more else all + more }

    private fun hostRule(request: Request): NetRule? {
        var name = request.host
        while (true) {
            hosts[name]?.let { if (it.fits(request)) return it }
            val dot = name.indexOf('.')
            if (dot < 0) return null
            name = name.substring(dot + 1)
        }
    }

    internal class Request(address: String, page: String, val types: Int) {
        val url = address.lowercase()
        val hostStart = url.indexOf("://").let { if (it < 0) 0 else it + 3 }
        val host = hostOf(url)
        val pageHost = hostOf(page.lowercase())
        val isThird by lazy(LazyThreadSafetyMode.NONE) { siteOf(host) != siteOf(pageHost) }
    }

    internal class Hide(val selector: String, val except: List<String>)

    /** [pattern] is empty when the host alone decides. */
    internal class NetRule(
        private val pattern: String, private val anchor: Anchor, private val isEnd: Boolean, private val regex: Regex?,
        val types: Int, val isThird: Boolean?, private val domains: List<String>, private val notDomains: List<String>,
        val isImportant: Boolean, val list: Int,
    ) {
        /** The same rule that carries its host itself. */
        fun on(host: String) = NetRule("$host^", Anchor.HOST, false, null, types, isThird, domains, notDomains, isImportant, list)

        fun fits(request: Request): Boolean {
            if (types and request.types == 0) return false
            if (isThird != null && isThird != request.isThird) return false
            if (domains.isNotEmpty() && domains.none { isIn(request.pageHost, it) }) return false
            return notDomains.none { isIn(request.pageHost, it) }
        }

        fun matches(request: Request): Boolean {
            if (!fits(request)) return false
            val url = request.url
            if (regex != null) return regex.containsMatchIn(url)
            return when (anchor) {
                Anchor.START -> glob(url, 0, 0)
                Anchor.NONE -> (0..url.length).any { (pattern.isEmpty() || isLike(url, it, pattern[0])) && glob(url, it, 0) }
                Anchor.HOST -> {
                    var at = request.hostStart
                    val end = at + request.host.length
                    while (true) {
                        if (glob(url, at, 0)) return true
                        at = url.indexOf('.', at) + 1
                        if (at <= 0 || at >= end) return false
                    }
                    @Suppress("UNREACHABLE_CODE") false
                }
            }
        }

        private fun isLike(url: String, at: Int, wanted: Char) = when (wanted) {
            '*' -> true
            '^' -> at >= url.length || isSeparator(url[at])
            else -> at < url.length && url[at] == wanted
        }

        /** "*" stands for anything, "^" for a character that divides parts of an address or for its end. */
        private fun glob(url: String, start: Int, from: Int): Boolean {
            var u = start
            var p = from
            var star = -1
            var tried = 0
            while (true) {
                if (p == pattern.length && (!isEnd || u >= url.length)) return true
                if (p < pattern.length && pattern[p] == '*') {
                    star = ++p
                    tried = u
                } else if (p < pattern.length && isLike(url, u, pattern[p])) {
                    p++
                    if (u < url.length) u++
                } else {
                    if (star < 0 || tried >= url.length) return false
                    u = ++tried
                    p = star
                }
            }
        }

        /** Parts of the address that have to be there as whole words, for a quick search. */
        fun words(): List<String> {
            if (regex != null) return emptyList()
            val found = mutableListOf<String>()
            var start = 0
            while (start < pattern.length) {
                if (!isWord(pattern[start])) { start++; continue }
                var end = start
                while (end < pattern.length && isWord(pattern[end])) end++
                val isWholeBefore = if (start == 0) anchor != Anchor.NONE else pattern[start - 1] != '*'
                val isWholeAfter = if (end == pattern.length) isEnd else pattern[end] != '*'
                if (isWholeBefore && isWholeAfter && end - start > 1) found += pattern.substring(start, end)
                start = end
            }
            return found
        }
    }

    internal enum class Anchor { NONE, START, HOST }

    /** Finds the rules worth trying by the words of the address. */
    private class Index(rules: List<NetRule>) {
        private val byWord = HashMap<String, MutableList<NetRule>>()
        private val rest = mutableListOf<NetRule>()

        init {
            for (rule in rules) {
                val word = rule.words().filter { it !in COMMON }.minByOrNull { byWord[it]?.size ?: 0 }
                if (word == null) rest += rule else byWord.getOrPut(word) { ArrayList(1) } += rule
            }
        }

        fun find(request: Request): NetRule? {
            val url = request.url
            var start = 0
            while (start < url.length) {
                if (!isWord(url[start])) { start++; continue }
                var end = start
                while (end < url.length && isWord(url[end])) end++
                if (end - start > 1) byWord[url.substring(start, end)]?.let { rules -> for (rule in rules) if (rule.matches(request)) return rule }
                start = end
            }
            return rest.firstOrNull { it.matches(request) }
        }
    }

    class Builder {
        internal val hosts = HashMap<String, NetRule>()
        private val wholeHosts = HashMap<Int, NetRule>()
        internal val blocks = mutableListOf<NetRule>()
        internal val exceptions = mutableListOf<NetRule>()
        internal val simple = HashSet<String>()
        internal val generic = LinkedHashSet<String>()
        internal val never = HashSet<String>()
        private val specialRules = HashMap<String, MutableList<Hide>>()
        internal val special: Map<String, List<Hide>> get() = specialRules
        internal val shown = HashMap<String, MutableSet<String>>()

        /** [number] is what [FilterEngine.blocks] gives back for the rules of this list. */
        fun add(lines: Sequence<String>, number: Int) = apply { for (line in lines) add(line.trim(), number) }

        fun build() = FilterEngine(this)

        private fun add(line: String, number: Int) {
            if (line.length < 3 || line[0] == '!' || line[0] == '[') return
            val mark = line.indexOf('#')
            if (mark >= 0) {
                // Other marks are for rules that need scripts.
                if (line.startsWith("##", mark)) return addHide(line.substring(0, mark), line.substring(mark + 2))
                if (line.startsWith("#@#", mark)) return addShow(line.substring(0, mark), line.substring(mark + 3))
                if (OTHER_MARKS.any { line.startsWith(it, mark) }) return
            }
            addNet(line, number)
        }

        private fun addHide(sites: String, selector: String) {
            if (!isPlain(selector)) return
            if (sites.isEmpty()) {
                if (isSimple(selector)) simple += selector else generic += selector
                return
            }
            val (except, only) = sites.split(',').filter { it.isNotEmpty() }.partition { it[0] == '~' }
            if (only.isNotEmpty()) {
                val hide = Hide(selector, except.map { it.drop(1) })
                for (site in only) if ('*' !in site.removeSuffix(".*") && '/' !in site) specialRules.getOrPut(site) { ArrayList(1) } += hide
                return
            }
            for (site in except) shown.getOrPut(site.drop(1)) { HashSet() } += selector
            if (isSimple(selector)) simple += selector else generic += selector
        }

        private fun addShow(sites: String, selector: String) {
            if (sites.isEmpty()) never += selector
            for (site in sites.split(',')) if (site.isNotEmpty() && site[0] != '~') shown.getOrPut(site) { HashSet() } += selector
        }

        private fun addNet(line: String, number: Int) {
            if (line.startsWith("||") && line.endsWith("^")) {
                // Half of all lines are like this.
                val host = line.substring(2)
                if (isHost(host)) return addHost(host.dropLast(1), wholeHosts.getOrPut(number) { NetRule("", Anchor.HOST, false, null, Load.ANY, null, emptyList(), emptyList(), false, number) })
            }
            val isException = line.startsWith("@@")
            var pattern = if (isException) line.substring(2) else line
            var types = 0
            var notTypes = 0
            var isThird: Boolean? = null
            var isImportant = false
            var domains = emptyList<String>()
            var notDomains = emptyList<String>()
            val isRegex = pattern.length > 2 && pattern[0] == '/' && (pattern.endsWith("/") || "/$" in pattern)
            val mark = if (isRegex) pattern.lastIndexOf("/$").let { if (it < 0) -1 else it + 1 } else pattern.lastIndexOf('$')
            if (mark >= 0) {
                for (option in pattern.substring(mark + 1).split(',')) {
                    val isNot = option.startsWith("~")
                    val name = option.removePrefix("~").substringBefore('=')
                    val type = TYPES[name]
                    when {
                        type != null -> if (isNot) notTypes = notTypes or type else types = types or type
                        name == "third-party" || name == "3p" -> isThird = !isNot
                        name == "first-party" || name == "1p" -> isThird = isNot
                        name == "important" -> isImportant = true
                        name == "domain" || name == "from" -> {
                            val (not, only) = option.substringAfter('=').lowercase().split('|').filter { it.isNotEmpty() && '/' !in it }.partition { it[0] == '~' }
                            domains = only
                            notDomains = not.map { it.drop(1) }
                            // A domain given as an expression cannot be told from no domain at all.
                            if (only.isEmpty() && not.isEmpty()) return
                        }
                        name == "match-case" || name == "redirect" || name == "reason" || name.isEmpty() || name.all { it == '_' } -> Unit
                        // It does something else than blocking.
                        else -> return
                    }
                }
                pattern = pattern.substring(0, mark)
            }
            if (types == 0) types = Load.ANY and notTypes.inv()
            val regex = if (!isRegex) null else runCatching { Regex(pattern.trim('/'), RegexOption.IGNORE_CASE) }.getOrNull() ?: return
            pattern = pattern.lowercase()
            var anchor = Anchor.NONE
            if (pattern.startsWith("||")) {
                anchor = Anchor.HOST
                pattern = pattern.substring(2)
            } else if (pattern.startsWith("|")) {
                anchor = Anchor.START
                pattern = pattern.substring(1)
            }
            val isEnd = pattern.endsWith("|")
            pattern = pattern.removeSuffix("|").trim('*')
            // Such a rule would stop everything.
            if (pattern.isEmpty() && domains.isEmpty()) return
            val rule = NetRule(pattern, anchor, isEnd, regex, types, isThird, domains, notDomains, isImportant, number)
            if (isException) {
                exceptions += rule
            } else if (anchor == Anchor.HOST && !isEnd && domains.isEmpty() && notDomains.isEmpty() && isHost(pattern)) {
                addHost(pattern.dropLast(1), rule)
            } else {
                blocks += rule
            }
        }

        private fun addHost(host: String, rule: NetRule) {
            val old = hosts[host]
            when {
                old == null -> hosts[host] = rule
                // The wider of two rules about one host is enough.
                (old.isThird == null || old.isThird == rule.isThird) && old.types and rule.types == rule.types -> Unit
                (rule.isThird == null || old.isThird == rule.isThird) && old.types and rule.types == old.types -> hosts[host] = rule
                else -> blocks += if (rule.types == Load.ANY && rule.isThird == null) hosts.put(host, rule)!!.let { it.on(host) } else rule.on(host)
            }
        }

        private fun isPlain(selector: String) = selector.isNotEmpty() && selector[0] != '+' && selector[0] != '^' &&
            '{' !in selector && (':' !in selector || NOT_CSS.none { it in selector })

        /** Regular expressions are slow on phones, and there are a hundred thousand lines to look at. */
        private fun isSimple(selector: String): Boolean {
            if (selector.length < 2 || selector[0] != '.' && selector[0] != '#') return false
            for (i in 1 until selector.length) selector[i].let { if (!(it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-')) return false }
            return true
        }

        private fun isHost(pattern: String): Boolean {
            if (pattern.length < 2 || pattern[pattern.length - 1] != '^') return false
            for (i in 0 until pattern.length - 1) pattern[i].let { if (!(it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-')) return false }
            return true
        }
    }

    companion object {
        private val TYPES = mapOf(
            "script" to Load.SCRIPT, "image" to Load.IMAGE, "stylesheet" to Load.STYLE, "css" to Load.STYLE, "xmlhttprequest" to Load.DATA,
            "xhr" to Load.DATA, "subdocument" to Load.FRAME, "frame" to Load.FRAME, "media" to Load.MEDIA, "font" to Load.FONT, "object" to Load.OTHER,
            "ping" to Load.OTHER, "other" to Load.OTHER, "websocket" to Load.OTHER, "webrtc" to Load.OTHER, "popup" to Load.POPUP, "popunder" to Load.POPUP,
            "document" to Load.PAGE, "doc" to Load.PAGE, "all" to (Load.ANY or Load.POPUP), "elemhide" to Load.KEEP_ALL, "ehide" to Load.KEEP_ALL,
            "generichide" to Load.KEEP_GENERIC, "ghide" to Load.KEEP_GENERIC,
        )
        private val OTHER_MARKS = listOf("#?#", "#$#", "#%#", "#@?#", "#@$#", "#@%#", "#$?#")
        private val NOT_CSS = listOf(
            ":has-text(", ":contains(", ":matches-", ":upward(", ":xpath(", ":-abp-", ":remove(", ":style(", ":nth-ancestor(", ":watch-attr(",
            ":min-text-length(", ":others(", ":if(", ":if-not(", ":remove-", ":shadow(",
        )
        /** Words of nearly every address. */
        private val COMMON = setOf("http", "https", "www", "com", "net", "org", "js", "html", "php", "ru")

        private fun isWord(c: Char) = c in 'a'..'z' || c in '0'..'9' || c == '%'
        private fun isSeparator(c: Char) = !(c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-' || c == '.' || c == '%')

        fun hostOf(url: String): String {
            val scheme = url.indexOf("://")
            if (scheme < 0) return ""
            var end = scheme + 3
            while (end < url.length && url[end] != '/' && url[end] != '?' && url[end] != '#') end++
            return url.substring(scheme + 3, end).substringAfterLast('@').substringBefore(':')
        }

        /** "a.b.com" gives itself, "b.com" and "com", then "a.b.*" and "b.*" for rules about a name in every zone. */
        private fun parents(host: String): List<String> {
            val all = generateSequence(host) { name -> name.substringAfter('.', "").ifEmpty { null } }.toList()
            val zone = siteOf(host).substringAfter('.', "")
            return all + all.mapNotNull { if (zone.isNotEmpty() && it.endsWith(".$zone")) it.removeSuffix(zone) + "*" else null }
        }

        private fun isIn(host: String, domain: String): Boolean {
            if (domain.endsWith(".*")) return ".$host".contains(".${domain.dropLast(1)}")
            return host.endsWith(domain) && (host.length == domain.length || host[host.length - domain.length - 1] == '.')
        }

        /** The part of the host that belongs to one owner: "bbc.co.uk", "example.com". Zones like "co.uk" are recognised by their short names. */
        fun siteOf(host: String): String {
            val parts = host.split('.')
            if (parts.size <= 2 || parts.last().all { it.isDigit() }) return host
            val isDouble = parts.last().length == 2 && parts[parts.size - 2] in ZONES
            return parts.takeLast(if (isDouble) 3 else 2).joinToString(".")
        }
        private val ZONES = setOf(
            "co", "com", "org", "net", "gov", "edu", "ac", "mil", "ne", "or", "go", "gob", "gen", "biz", "info", "in", "ltd", "plc", "me", "nom",
            "msk", "spb", "kiev", "kyiv", "lviv", "odessa", "kharkov", "dp",
        )
    }
}
