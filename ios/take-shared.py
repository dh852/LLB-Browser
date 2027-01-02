"""Takes the code and the resources that both apps share from the Android app. Usage: take-shared.py FOLDER"""
import os, re, sys
import xml.etree.ElementTree as ET

here = os.path.dirname(os.path.abspath(__file__))
android = os.path.join(here, "..", "app", "src", "main")
source = os.path.join(android, "java", "app", "learnbrowser")
target = sys.argv[1]
NS = "{http://schemas.android.com/apk/res/android}"

# These touch the phone itself and are written anew in src/iosMain/kotlin/app.
OWN = """
MainActivity LearnBrowserApp ShareActivity
ai/ComputerFinder
aloud/AloudService aloud/Speaker
data/PhoneEar data/InterfaceLanguage data/LetterSounds data/Pronunciation
files/DownloadNews files/DownloadService
ui/GuideScreen ui/SiteRequestDialog
web/DoubleTap web/GoogleTranslate web/Incognito web/FileLines web/LocalPlayer web/PagePlayer web/PageSearch web/TabPictures
""".split()

exec(open(os.path.join(here, "patches.py"), encoding="utf-8").read())


def write(path, text):
    path = os.path.join(target, path)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    # An unchanged file keeps its time, so that less is built again.
    if os.path.exists(path) and open(path, encoding="utf-8").read() == text:
        return
    open(path, "w", encoding="utf-8").write(text)


def take(name):
    text = open(os.path.join(source, name + ".kt"), encoding="utf-8").read()
    for old, new in PATCHES.get(name, []):
        if old.startswith("re:"):
            text, count = re.subn(old[3:], lambda m: new if new is not None else f"letters[{m[1]}] = (letters[{m[1]}] ?: 0) + {m[2]}", text)
        else:
            text, count = text.replace(old, new), text.count(old)
        if not count:
            sys.exit(f"{name}: nothing to replace: {old[:80]}")
    for old, new in EVERYWHERE:
        text = re.sub(old, new, text)
    more = "import shim.*\n"
    if "Dispatchers.IO" in text:
        more += "import kotlinx.coroutines.IO\n"
    return re.sub(r"(?m)^(package .*)$", lambda m: m.group(1) + "\n\n" + more, text, count=1)


wanted = set()
for folder, _, files in os.walk(source):
    for file in files:
        name = os.path.relpath(os.path.join(folder, file), source)[:-3].replace(os.sep, "/")
        if name in OWN:
            continue
        wanted.add(f"kotlin/{name}.kt")
        write(f"kotlin/{name}.kt", take(name))


def plain(node):
    text = "".join(node.itertext())
    text = re.sub(r"\s+", " ", text).strip()
    if len(text) > 1 and text[0] == text[-1] == '"':
        text = text[1:-1]
    return re.sub(r"\\(u[0-9a-fA-F]{4}|.)", lambda m: {"n": "\n", "t": "\t"}.get(m.group(1), chr(int(m.group(1)[1:], 16)) if len(m.group(1)) == 5 else m.group(1)), text)


def quoted(text):
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$").replace("\n", "\\n").replace("\t", "\\t") + '"'


def strings(folder):
    root = ET.parse(os.path.join(android, "res", folder, "strings.xml")).getroot()
    return ({n.get("name"): plain(n) for n in root.findall("string")},
            {n.get("name"): {i.get("quantity"): plain(i) for i in n.findall("item")} for n in root.findall("plurals")})


(en, en_plurals), (ru, ru_plurals) = strings("values"), strings("values-ru")
# What an iPhone does in its own way.
en |= {"voice_nowhere": "Needs the computer with the AI", "warn_of_danger_note": "Safari's check of dangerous sites"}
ru |= {"voice_nowhere": "Нужен компьютер с ИИ", "warn_of_danger_note": "Та же проверка, что в Safari"}
names = list(en)
drawables = sorted(f[:-4] for f in os.listdir(os.path.join(android, "res", "drawable")) if f.endswith(".xml"))
raws = sorted(f.rsplit(".", 1)[0] for f in os.listdir(os.path.join(android, "res", "raw")))


def ids(kind, all_names):
    lines = "\n".join(f"        const val {n} = {i}" for i, n in enumerate(all_names))
    return f"    object {kind} {{\n{lines}\n    }}\n"


plurals = list(en_plurals)
write("kotlin/R.kt", "package app.learnbrowser\n\nobject R {\n" + ids("string", names) + ids("plurals", plurals) + ids("drawable", drawables) + ids("raw", raws) + "}\n")


def table(name, values):
    parts = [values[i:i + 100] for i in range(0, len(values), 100)]
    out = "".join(f"private fun {name}{i}() = arrayOf<String>(\n" + "".join(f"    {v},\n" for v in part) + ")\n" for i, part in enumerate(parts))
    return out + f"internal val {name}: Array<String> by lazy {{ " + " + ".join(f"{name}{i}()" for i in range(len(parts))) + " }\n"


def plural_table(name, values):
    rows = ",\n".join("    mapOf(" + ", ".join(f'"{k}" to {quoted(v)}' for k, v in values.get(p, en_plurals[p]).items()) + ")" for p in plurals)
    return f"internal val {name} = listOf(\n{rows},\n)\n"


write("kotlin/TextTables.kt", "package app.learnbrowser\n\n" + table("english", [quoted(en[n]) for n in names]) + table("russian", [quoted(ru.get(n, en[n])) for n in names])
      + plural_table("englishPlurals", en_plurals) + plural_table("russianPlurals", ru_plurals)
      + "internal val rawNames = listOf(" + ", ".join(f'"{r}"' for r in raws) + ")\n")


def color(value):
    if value is None:
        return "null"
    value = "FF" + value[1:] if len(value) == 7 else value[1:]
    return f"SolidColor(Color(0x{value}))"


def parts(node):
    out = ""
    for child in node:
        if child.tag == "group":
            args = ", ".join(f"{b} = {child.get(NS + a)}f" for a, b in [("pivotX", "pivotX"), ("pivotY", "pivotY"), ("scaleX", "scaleX"), ("scaleY", "scaleY"),
                             ("translateX", "translationX"), ("translateY", "translationY")] if child.get(NS + a))
            out += f"    addGroup({args})\n{parts(child)}    clearGroup()\n"
        else:
            args = f'addPathNodes("{child.get(NS + "pathData")}"), fill = {color(child.get(NS + "fillColor"))}'
            if child.get(NS + "strokeColor"):
                args += f", stroke = {color(child.get(NS + 'strokeColor'))}, strokeLineWidth = {child.get(NS + 'strokeWidth')}f"
                if child.get(NS + "strokeLineCap"):
                    args += f", strokeLineCap = StrokeCap.{child.get(NS + 'strokeLineCap').capitalize()}"
                if child.get(NS + "strokeLineJoin"):
                    args += f", strokeLineJoin = StrokeJoin.{child.get(NS + 'strokeLineJoin').capitalize()}"
            out += f"    addPath({args})\n"
    return out


icons = """package app.learnbrowser

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

object Icons {
    private val made = HashMap<Int, ImageVector>()
    fun get(id: Int): ImageVector = made.getOrPut(id) { ALL[id]() }
}

"""
for name in drawables:
    root = ET.parse(os.path.join(android, "res", "drawable", name + ".xml")).getroot()
    size = lambda a: root.get(NS + a).replace("dp", "")
    icons += (f'private fun {name}() = ImageVector.Builder("{name}", {size("width")}.dp, {size("height")}.dp, {size("viewportWidth")}f, {size("viewportHeight")}f).apply {{\n'
              + parts(root) + "}.build()\n\n")
icons += "private val ALL = listOf(" + ", ".join("::" + d for d in drawables) + ")\n"
write("kotlin/Icons.kt", icons)
wanted |= {"kotlin/R.kt", "kotlin/TextTables.kt", "kotlin/Icons.kt"}

for folder, _, files in os.walk(os.path.join(target, "kotlin")):
    for file in files:
        path = os.path.join(folder, file)
        if os.path.relpath(path, target).replace(os.sep, "/") not in wanted:
            os.remove(path)
