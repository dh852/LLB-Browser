# Small changes in the shared files. The first part goes over all of them.
DEAD = ("ContentValues FilterInputStream ClipData ClipboardManager DownloadManager Handler Looper Message Color Manifest PackageManager ContextCompat LifecycleEventEffect "
        "Lifecycle LocalView LocalConfiguration MediaServer MainActivity MessageFormat BufferedInputStream DataInputStream ViewConfiguration ViewGroup").split()
EVERYWHERE = [
    (r"(?m)^import (?!androidx\.compose)\S+\.(" + "|".join(DEAD) + r")\n|^import androidx\.compose\.ui\.platform\.(LocalView|LocalConfiguration)\n|^import android\.provider\..*\n", ""),
    (r"(?<![\w.])String\.format\(", "formatted("),
    (r"@(Synchronized|JvmInline|StringRes|RawRes)\s+", ""),
    (r"(?m)^import android\.annotation\..*\n|^import androidx\.annotation\..*\n", ""),
    (r"(?m)^import (com\.k2fsa|com\.google|org\.apache|android\.(database|speech|media|view|provider|app\.(Down|Not|Serv|Act|Local|Pend|Key)|content\.(Clip|Broad|res)|graphics\.(Canvas|Image|Rect$)|text\.format\.Form2)|kotlinx\.coroutines\.tasks)\S*\n", ""),
    (r"(?m)^import android\.webkit\.(?!MimeTypeMap).*\n|^import androidx\.webkit.*\n|^import android\.net\.http.*\n|^import androidx\.(core\.view|lifecycle\.(Lifecycle|compose|repeat))\S*\n|^import androidx\.activity\.compose\.LocalActivity\n|^import androidx\.compose\.ui\.viewinterop\.AndroidView\n|^import java\.(net\.(Inet4?|Server|Socket|Network))\S*\n|^import android\.app\.(Activity)\n|^import javax\..*\n|^import android\.graphics\.ImageDecoder\n|^import androidx\.core\.content\.(FileProvider|ContextCompat).*\n|^import android\.(Manifest|content\.pm|os\.Environment|text\.Html).*\n", ""),
    (r"\.class\.java|\bBoolean::class\.javaObjectType\b", "Boolean::class"),
    (r"(?m)^import java\.nio\.charset.*\n", ""),
    (r"@SuppressLint\([^)]*\)( //.*)?\s*", ""),
    (r"@RequiresApi\([^)]*\)\s*", ""),
    (r"(?m)^( *)@Volatile", r"\1@kotlin.concurrent.Volatile"),
]


def cut(start, end=r"\Z"):
    """From the first text to just before the second one, both regular expressions."""
    return (rf"re:(?ms){start}.*?(?={end})", "")


PATCHES = {
    # The stores keep plain files here, not tables, see app/data/Stores.kt.
    "data/WordStore": [cut(r"^/\*\* Words the user marked")],
    "data/SiteStore": [cut(r"^/\*\* History, bookmarks")],
    # The phone has no download manager of its own.
    "data/Downloads": [
        cut(r"    private val manager get", r"    companion object"),
        ("    companion object", "    fun all() = emptyList<SavedFile>()\n    fun remove(id: Long) = Unit\n\n    companion object"),
    ],
    # The voices of sherpa-onnx do not run here: only those of the phone and of the computer.
    "data/VoicePack": [cut(r"^/\*\*\n \* The files of a free neural voice")],
    "data/NaturalVoice": [
        cut(r"^/\*\* Kokoro through sherpa-onnx", r"^/\*\*\n \* The natural voice"),
        cut(r"    constructor\(context: Context", r"    override var making"),
        ("    private val play: (Speech) -> Unit", "    private val play: (Speech) -> Unit"),
        cut(r"^/\*\* Plays the recordings"),
    ],
    "data/Voice": [cut(r"^/\*\* The speech of the phone itself")],
    "data/LanguageFinder": [cut(r"^/\*\* Works on the phone, without"), ("MlKitGuesses()::of", "::systemGuesses")],
    "data/QuickTranslator": [cut(r"^class MlKitTranslator")],
    "aloud/Voices": [
        cut(r"    private val engine: OfflineTts", r"    companion object"),
        ("class SupertonicVoice(folder: File, threads: Int) : AloudVoice {",
         "class SupertonicVoice(folder: File, threads: Int) : AloudVoice {\n    override suspend fun make(text: String, language: Language, voice: Int): Sound? = null\n    override fun close() = Unit\n"),
        cut(r"^/\*\* The speech of the phone. It makes files"),
    ],
    "aloud/OwnVoices": [("re:(?m)^import (android\\.icu|java\\.io)\\..*\\n", ""), cut(r"^/\*\*\n \* Voices for sherpa-onnx")],
    # The common folder is the app's own part of the Files app.
    "files/Shelves": [
        cut(r"^/\*\* The Download folder since Android 10"),
        (r"re:(?s)Uri\? = try \{\n    FileProvider.*?\n\}\n(?=\n)", "Uri? = Uri.fromFile(file)\n"),
    ],
    "files/FileStore": [
        ("re:(?s)private val device: Shelf = if.*?\n    \\}\n", "private val device: Shelf = DiskShelf(context, Area.DEVICE, context.documents)\n"),
        cut(r"    /\*\* Older versions of Android let no app", r"    fun cleanUp"),
        ("    fun cleanUp", "    val deviceNeedsPermission get() = false\n    val deviceIsPartial get() = false\n\n    fun cleanUp"),
    ],
    "files/PrivateLock": [
        ("MessageDigest.isEqual(hash(pin, salt), ", "hash(pin, salt).contentEquals("),
        ("re:(?m)^import javax.*\n", ""),
        ("re:SecretKeyFactory.*\\.encoded", "app.learnbrowser.slowHash(pin, salt, 120_000)"),
    ],
    "web/SiteInfo": [
        cut(r"^internal fun SslCertificate.read", r"^/\*\* A site wants to use"),
        cut(r"^/\*\* Cookies and other things"),
    ],
    "web/Windows": [cut(r"^/\*\* A link that leads out of")],
    "web/ReaderWebView": [cut(r"^/\*\*\n \* The page\. The app asks")],
    "web/LoadProblem": [cut(r"^/\*\* \[code\] is one of")],
    "PlayerModel": [
        (r"re:(?s)/\*\* The page has taken the whole.*?\n\}\n", '/** The page has taken the whole screen, usually for a video. */\nclass FullScreen(val view: platform.UIKit.UIView, private val onLeave: () -> Unit) {\n    fun leave() = onLeave()\n}\n'),
        ("application.resources.configuration.locales[0].language", "Texts.language"),
        (r"re:(?s)resolver\.query\(address.*?else null \}", "address.lastPathSegment"),
        ("Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()", "bytes.decodeToString(throwOnInvalidSequence = true)"),
        ('Charset.forName("windows-1251")', 'charset("windows-1251")'),
    ],
    "BrowserViewModel": [
        (r"re:(?s)val name = runCatching \{.*?\}\.getOrNull\(\)", "val name = uri.lastPathSegment"),
        ("ear = PhoneEar(application)", "ear = null"),
        ("import app.learnbrowser.data.PhoneEar\n", ""),
        ("NaturalVoice(application, settings, pack, computerVoice)", "app.learnbrowser.data.naturalVoice(application, settings, pack, computerVoice)"),
        ("import app.learnbrowser.data.KokoroSpeaking\n", ""),
    ],
    "PicturesModel": [
        ("shareChooser(application, send)", "Intent.createChooser(send, null)"),
        (r"re:application\.getSystemService\(ClipboardManager.*\n", "platform.UIKit.UIPasteboard.generalPasteboard.setImage(platform.UIKit.UIImage(contentsOfFile = file.path))\n"),
        (r"re: *send\.clipData = .*\n", ""),
    ],
    "books/BookPages": [
        ("https://$HOST/", "llb-book://$HOST/"),
        ("context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES", "app.learnbrowser.isDarkPhone()"),
        ("'self'", "llb-book:"),
        ('Html.fromHtml(html.replace(NOT_TEXT, ""), Html.FROM_HTML_MODE_COMPACT).toString()', 'app.learnbrowser.books.plainText(html.replace(NOT_TEXT, ""))'),
    ],
    "ui/BrowserScreen": [
        (r"re:(?m)^    LifecycleEventEffect\(.*\n", ""),
        (r"re:(?s)key\(web\) \{ AndroidView\(.*?\n                    \) \}", "if (!isHome && model.player.full == null) key(web) { ViewHost(web.view) }"),
        cut(r"^/\*\* The clock and the other signs", r"^@Composable\ninternal fun BarButton"),
        ("ViewConfiguration.getDoubleTapTimeout()", "300"),
    ],
    "ui/PlayerScreens": [
        ("AndroidView({ full.view.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize())", "ViewHost(full.view)"),
        cut(r"^/\*\* Without the bars of the system", r"^@Composable\nfun PlayerSettings"),
    ],
    "ui/GuideScreen": [
        ("shareChooser(context, send)", "Intent.createChooser(send, null)"),
        ("import app.learnbrowser.shareChooser\n", ""),
    ],
    "ui/AddressBar": [
        ("shareChooser(context, send)", "Intent.createChooser(send, null)"),
        ("import app.learnbrowser.shareChooser\n", ""),
        (r"re:    context\.getSystemService\(ClipboardManager.*\n", "    platform.UIKit.UIPasteboard.generalPasteboard.string = text\n"),
        (r"re:(?s)    // Newer versions of Android show what was copied themselves\..*?\n    \}\n", "    Toast.makeText(context, R.string.link_copied, Toast.LENGTH_SHORT).show()\n"),
    ],
    "ui/PictureSheet": [
        (", decorFitsSystemWindows = false", ""),
        (r"re:(?s)private fun read\(resolver.*", "private fun read(resolver: ContentResolver, file: Uri): Result<Bitmap> = runCatching { Bitmap.read(resolver.openInputStream(file)!!.use { it.readBytes() }, MAX_SIDE)!! }\n"),
    ],
    "ui/FileTiles": [
        (r"re:(?s)object : LruCache<String, Bitmap>\(.*?\n\}", "LruCache<String, Bitmap>(120)"),
        (r"re:(?s)private fun load\(context: Context.*", "private fun load(context: Context, entry: Entry): Bitmap? = app.learnbrowser.thumbnailOf(entry, SIDE)\n"),
    ],
    "ui/DownloadsScreen": [
        (r"re:(?m)^    LifecycleEventEffect\(.*\n", ""),
        (r"re:(?m)^    DisposableEffect\(Unit\) \{ onDispose\(files::close\) \}\n", "    DisposableEffect(Unit) { onDispose(files::close) }\n    app.learnbrowser.ui.OnLeaving(files::onHidden, files::onShown)\n"),
        ("Manifest.permission.WRITE_EXTERNAL_STORAGE", '""'),
        (r"re:(?m)^private const val ALL_FILES.*\n", ""),
        (r"re:(?s)    val window = LocalActivity.*?\n    \}\n\}", "}"),
        (r"re:(?s)                val app = Uri\.parse\(\"package.*?\n                \}\n", ""),
    ],
    "ui/SettingsScreens": [
        # An iPhone keeps the cookies of other sites away by itself.
        ("    Option(R.string.foreign_cookies, R.string.foreign_cookies_note, foreignCookies, onForeignCookies)\n", ""),
        ("    val activity = LocalActivity.current\n", ""),
        (r"re: *if \(Build\.VERSION\.SDK_INT < 33\).*\n", ""),
        ('context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()', "app.learnbrowser.versionOfApp()"),
        (r"re:(?s)    val owner = LocalLifecycleOwner.*?\n\}", "    LaunchedEffect(model.computer?.address) { model.watchComputer() }\n}"),
    ],
    "ui/FileDialogs": [
        (r"re:(?s)Build\.VERSION\.SDK_INT < 33 \|\|\n.*?PERMISSION_GRANTED", "true"),
        ("Manifest.permission.POST_NOTIFICATIONS", '""'),
    ],
    "files/FilesModel": [
        ("shareChooser(application, send)", "Intent.createChooser(send, null)"),
        ("import app.learnbrowser.shareChooser\n", ""),
        ("Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)", "Intent(Intent.ACTION_VIEW, entry.address)"),
        ("Intent(Intent.ACTION_VIEW).setDataAndType(entry.address, entry.type.ifEmpty { \"*/*\" })", "Intent(Intent.ACTION_VIEW, entry.address)"),
        ("putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)", "putFiles(files)"),
        (r"re:(?m)^ *send\.clipData = .*\n", ""),
    ],
    "web/PageTranslation": [
        (r"re:letters\.merge\((\w+), (.*?), Int::plus\)", None),
    ],
    "web/Pictures": [("throw IOException(e)", "throw IOException(e.message)")],
    "web/Tabs": [
        (r"re:(?s)Handler\(Looper\.getMainLooper\(\)\)\.post \{\n.*?web\.destroy\(\)\n        \}", "platform.Foundation.NSOperationQueue.mainQueue.addOperationWithBlock { web.destroy() }"),
    ],
    "ai/ComputerVoice": [("tag(Boolean::class.javaObjectType) == true", "tag<Boolean>() == true"), ("tag(Boolean::class.javaObjectType, isAway)", "tag(isAway)")],
    "books/Fb2": [],
    "ui/LanguageScreens": [("LocalConfiguration.current", "app.learnbrowser.Texts.language")],
    "files/Loader": [("CookieManager.getInstance().getCookie(load.url)", "null as String?")],
    "adblock/AdBlocker": [
        # What the phone stops by itself needs the rules in its own form.
        ("        isReady.countDown()\n    }\n\n    private fun fileOf", "        isReady.countDown()\n        val files = wanted.map(::fileOf).filter { it.exists() }\n"
         "        app.learnbrowser.web.AdRules.build(files, files.joinToString(\"-\", \"a\") { \"${it.name.take(4)}${it.lastModified() / 1000}\" })\n    }\n\n    private fun fileOf"),
    ],
}
