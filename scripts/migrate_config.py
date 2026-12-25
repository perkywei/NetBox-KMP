#!/usr/bin/env python3
"""Migrate ConfigScreen.kt + AiAssistantScreen.kt to commonMain."""
from pathlib import Path
import re

SRC = Path("E:/mihomo/NetBox-main/app/src/main/java/com/netbox/app/ui/screens")
DST = Path("E:/mihomo/NetBox-KMP/composeApp/src/commonMain/kotlin/com/netbox/app/ui/screens")


def cleanup(text: str) -> str:
    text = text.replace("import androidx.activity.compose.BackHandler",
                        "import androidx.compose.ui.backhandler.BackHandler")
    text = text.replace("import org.json.JSONObject", "import com.netbox.app.common.json.JSONObject")
    text = text.replace("import org.json.JSONArray", "import com.netbox.app.common.json.JSONArray")
    text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(([^)]*)\)\)',
                  r'com.netbox.app.common.TimeFormat.format("\1", \2)', text)
    text = text.replace("import java.text.SimpleDateFormat\n", "")
    text = text.replace("import java.util.Date\n", "")
    text = text.replace("import java.util.Locale\n", "")
    text = text.replace("System.currentTimeMillis()", "com.netbox.app.common.platformBridge().currentTimeMillis()")
    text = text.replace("import com.netbox.app.backend.LocalBackend\n", "import com.netbox.app.state.AppState\n")
    text = text.replace("import com.netbox.app.backend.RootBackend\n", "import com.netbox.app.state.AppState\n")
    text = re.sub(r"\b(LocalBackend|RootBackend)\.", "AppState.backend.", text)
    text = text.replace('val prefs = remember(context) { context.getSharedPreferences("netbox_prefs", Context.MODE_PRIVATE) }',
                        'val prefs = com.netbox.app.common.LocalPrefs')
    text = text.replace("    val context = LocalContext.current\n", "")
    text = text.replace("import androidx.compose.ui.platform.LocalContext\n", "")
    text = text.replace("import android.content.Context\n", "")
    text = text.replace("import android.content.ClipboardManager\n", "")
    text = text.replace("import android.content.ClipData\n", "")
    # NetworkPrefs no longer takes Context
    text = re.sub(r"(NetworkPrefs\.\w+\()context,\s*", r"\1", text)
    text = re.sub(r"(NetworkPrefs\.\w+\()\s*context\s*\)", r"\1)", text)
    # ai config no longer takes prefs
    text = text.replace("AiConfigAgent.loadConfig(prefs)", "AiConfigAgent.loadConfig()")
    text = re.sub(r"AiConfigAgent\.saveConfig\(prefs,\s*", "AiConfigAgent.saveConfig(", text)
    return text


def remove_fn(text: str, name: str) -> str:
    m = re.search(r"(?:@Composable\s+)?(?:private\s+)?fun\s+" + re.escape(name) + r"\s*\(", text)
    if not m:
        return text
    start = m.start()
    i = text.find("{", m.end())
    depth, j = 0, i
    while j < len(text):
        if text[j] == "{":
            depth += 1
        elif text[j] == "}":
            depth -= 1
            if depth == 0:
                j += 1
                break
        j += 1
    pre = text[:start]
    pre = re.sub(r"(?:/\*\*.*?\*/\s*|//[^\n]*\n\s*|@\w+(?:\([^\n]*\))?\s*)+$", "", pre)
    return pre + text[j:]


# ---------------- ConfigScreen ----------------
t = cleanup((SRC / "ConfigScreen.kt").read_text(encoding="utf-8"))
for fn in ["CoreManagerEntryCard", "HotspotConfigTab", "HotspotFallbackDnsDialog"]:
    t = remove_fn(t, fn)
for line in [
    "    hasRoot: Boolean?,\n", "    hotspotVersion: String,\n", "    hotspotSettings: HotspotSettings,\n",
    "    onOpenCoreManager: (CoreKind) -> Unit,\n", "    onSaveHotspotSettings: (HotspotSettings) -> Unit,\n",
    "    onHotspotClean: () -> Unit,\n", "    var showHotspotDnsDialog by remember { mutableStateOf(false) }\n",
]:
    t = t.replace(line, "")
t = t.replace('val tabs = remember { listOf("Mihomo", "EasyTier", "TunHotspot") }',
              'val tabs = remember { listOf("Mihomo", "EasyTier") }')
t = re.sub(r"\n\s+2 -> HotspotConfigTab\([\s\S]*?\n\s+\)", "\n", t, count=1)
t = re.sub(r"\n\s+HotspotFallbackDnsDialog\([\s\S]*?\n\s+\)", "\n", t, count=1)
t = re.sub(r"\n\s+CoreManagerEntryCard\([\s\S]*?\n\s+\)", "\n", t, count=1)
# file picker -> PlatformBridge
t = re.sub(
    r"val picker = rememberLauncherForActivityResult\(ActivityResultContracts\.OpenDocument\(\)\) \{ uri ->[\s\S]*?\n    \}",
    """fun pickYaml() {
        com.netbox.app.common.platformBridge().pickTextFile { pickedName, content ->
            pickedName.let { n ->
                pickedName = n
                pickedContent = content
                if (name.isBlank() && n.isNotBlank()) name = n.removeSuffix(".yaml").removeSuffix(".yml")
            }
        }
    }""",
    t,
    count=1,
)
t = t.replace("onClick = { picker.launch(arrayOf(\"*/*\")) }", "onClick = { pickYaml() }")
t = t.replace("import androidx.activity.compose.rememberLauncherForActivityResult\n", "")
t = t.replace("import androidx.activity.result.contract.ActivityResultContracts\n", "")
t = t.replace("import android.provider.OpenableColumns\n", "")
t = t.replace("import com.netbox.app.data.HotspotSettings\n", "")
t = t.replace("import com.netbox.app.data.CoreKind\n", "")
t = t.replace("import android.content.Context\n", "")
# remove root-gated core manager entries and Mode switches
t = re.sub(r"hasRoot == true", "false", t)
t = t.replace("enabled = !busy && mihomoInstalled && false", "enabled = !busy && mihomoInstalled")
t = t.replace("if (hasRoot == true)", "if (false)")
t = t.replace("import com.netbox.app.ui.screens.CoreManagerScreen\n", "")
(DST / "ConfigScreen.kt").write_text(t, encoding="utf-8")
print("wrote ConfigScreen.kt", len(t.splitlines()), "lines")

# ---------------- AiAssistantScreen ----------------
t = cleanup((SRC / "AiAssistantScreen.kt").read_text(encoding="utf-8"))
t = t.replace("    hotspotSettings: HotspotSettings,\n", "")
t = t.replace("    useRoot: Boolean = true,\n", "")
t = t.replace("            hotspotSettings = hotspotSettings,\n", "")
t = t.replace("            useRoot = useRoot,\n", "")
t = t.replace("    useRoot: Boolean = true,\n", "")
t = t.replace("    useRoot = useRoot,\n", "")
t = t.replace("            hotspotSettings,\n", "")
t = t.replace("WindowInsets.ime.asPaddingValues().calculateBottomPadding()", "0.dp")
t = re.sub(r"val cm = context\.getSystemService\(Context\.CLIPBOARD_SERVICE\) as ClipboardManager\s*\n\s*cm\.setPrimaryClip\(ClipData\.newPlainText\([^)]*\)\)",
           "com.netbox.app.common.platformBridge().copyToClipboard(text)", t)
t = re.sub(r"AppState\.backend\.(readProfileContent|readEasyTierToml)\(context,", r"AppState.backend.\1(", t)
t = re.sub(r"AppState\.backend\.(saveProfileContent|saveEasyTierToml|updateProfileMeta|importProfileFromUrl|saveProfileContent)\(context,", r"AppState.backend.\1(", t)
t = re.sub(r"AppState\.backend\.(savePackageConfig|restoreBackupFromFile|exportBackupToDownload)\(context,", r"AppState.backend.\1(", t)
t = re.sub(r"(AppState\.backend\.\w+\([^)]*)\s*context\s*,", r"\1", t)
t = re.sub(r"AppState\.backend\.probeCoreCapabilities\(context\)", "AppState.backend.probeCoreCapabilities()", t)
t = t.replace("import com.netbox.app.data.HotspotSettings\n", "")
t = t.replace("import androidx.compose.foundation.layout.WindowInsets\n", "")
t = t.replace("if (useRoot)", "if (false)")
t = t.replace("if (runtimeContext.useRoot)", "if (false)")
t = t.replace("useRoot = runtimeContext.useRoot,", "")
t = t.replace("useRoot = false,", "")
t = t.replace("useRoot = true,", "")
t = t.replace(", useRoot = false", "")
# AiConfigAgent settings snapshot / patch signatures
t = t.replace("AiConfigAgent.serializeSettingsSnapshot(mihomoSettings, easyTierSettings, hotspotSettings, useRoot = false)",
              "AiConfigAgent.serializeSettingsSnapshot(mihomoSettings, easyTierSettings)")
t = t.replace("AiConfigAgent.serializeSettingsSnapshot(mihomoSettings, easyTierSettings, hotspotSettings)",
              "AiConfigAgent.serializeSettingsSnapshot(mihomoSettings, easyTierSettings)")
t = t.replace("AiConfigAgent.parseSettingsPatch(newSettingsJson, mihomoSettings, easyTierSettings, hotspotSettings)",
              "AiConfigAgent.parseSettingsPatch(newSettingsJson, mihomoSettings, easyTierSettings)")
t = t.replace("AiConfigAgent.parseSettingsPatch(rawJson, mihomoSettings, easyTierSettings, hotspotSettings)",
              "AiConfigAgent.parseSettingsPatch(rawJson, mihomoSettings, easyTierSettings)")
(DST / "AiAssistantScreen.kt").write_text(t, encoding="utf-8")
print("wrote AiAssistantScreen.kt", len(t.splitlines()), "lines")
