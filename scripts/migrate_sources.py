#!/usr/bin/env python3
"""One-off migration helper: translate NetBox-main Android sources to KMP commonMain."""
from pathlib import Path
import re

SRC = Path("E:/mihomo/NetBox-main/app/src/main/java/com/netbox/app")
DST = Path("E:/mihomo/NetBox-KMP/composeApp/src/commonMain/kotlin/com/netbox/app")


def write(rel: str, text: str):
    p = DST / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    print("wrote", p)


def common_cleanup(text: str) -> str:
    # BackHandler: AndroidX Activity -> Compose Multiplatform common
    text = text.replace("import androidx.activity.compose.BackHandler",
                        "import androidx.compose.ui.backhandler.BackHandler")
    # org.json -> pure-Kotlin commonMain shim
    text = text.replace("import org.json.JSONObject", "import com.netbox.app.common.json.JSONObject")
    text = text.replace("import org.json.JSONArray", "import com.netbox.app.common.json.JSONArray")
    # java.io.File -> Okio-backed AppFile
    text = text.replace("import java.io.File\n", "import com.netbox.app.common.AppFile\n")
    text = text.replace("File(", "AppFile(")
    # Date formatting
    text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(([^)]*)\)\)',
                  r'com.netbox.app.common.TimeFormat.format("\1", \2)', text)
    text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(\)\)',
                  r'com.netbox.app.common.TimeFormat.format("\1", com.netbox.app.common.platformBridge().currentTimeMillis())', text)
    text = text.replace("import java.text.SimpleDateFormat\n", "")
    text = text.replace("import java.util.Date\n", "")
    text = text.replace("import java.util.Locale\n", "")
    text = text.replace("System.currentTimeMillis()", "com.netbox.app.common.platformBridge().currentTimeMillis()")
    text = text.replace("Charsets.UTF_8", "")
    text = re.sub(r'\.readText\(\s*\)', '.readText()', text)
    text = re.sub(r'\.writeText\(([^,]+),\s*\)', r'.writeText(\1)', text)
    return text


def migrate_components():
    for name in ["CustomIcons.kt", "HintComponents.kt", "SegmentedTabBar.kt",
                 "TopBarActionButton.kt", "Transitions.kt"]:
        src = SRC / "ui" / "components" / name
        text = common_cleanup(src.read_text(encoding="utf-8"))
        # CustomIcons contains HotspotWave and RootShield; strip those two blocks
        if name == "CustomIcons.kt":
            text = re.sub(r"    val (HotspotWave|RootShield): ImageVector by lazy \{.*?\n    \}\n", "", text, flags=re.S)
        write("ui/components/" + name, text)

    theme = common_cleanup((SRC / "ui/theme/Theme.kt").read_text(encoding="utf-8"))
    write("ui/theme/Theme.kt", theme)


def drop_function(text: str, name: str) -> str:
    """Drop a top-level composable/function by brace matching from its declaration."""
    pattern = re.compile(r"(?:@Composable\s+)?(?:private\s+)?fun\s+" + re.escape(name) + r"\s*\(")
    m = pattern.search(text)
    if not m:
        return text
    start = m.start()
    # find opening brace of body
    i = text.find("{", m.end())
    if i < 0:
        return text
    depth = 0
    j = i
    while j < len(text):
        if text[j] == "{":
            depth += 1
        elif text[j] == "}":
            depth -= 1
            if depth == 0:
                j += 1
                break
        j += 1
    # include preceding annotations/doc comments
    pre = text[:start]
    pre = re.sub(r"(?:/\*\*.*?\*/\s*|//[^\n]*\n\s*|@\w+(?:\([^\n]*\))?\s*)+$", "", pre)
    return pre + text[j:]


if __name__ == "__main__":
    migrate_components()
