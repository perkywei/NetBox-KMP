#!/usr/bin/env python3
"""Migrate NetBox Compose UI to commonMain, stripping Root and Hotspot."""
from pathlib import Path
import re

SRC = Path("E:/mihomo/NetBox-main/app/src/main/java/com/netbox/app/ui/screens")
DST = Path("E:/mihomo/NetBox-KMP/composeApp/src/commonMain/kotlin/com/netbox/app/ui/screens")


def cleanup(text: str) -> str:
    text = text.replace("import androidx.activity.compose.BackHandler",
                        "import androidx.compose.ui.backhandler.BackHandler")
    text = text.replace("import org.json.JSONObject", "import com.netbox.app.common.json.JSONObject")
    text = text.replace("import org.json.JSONArray", "import com.netbox.app.common.json.JSONArray")
    text = text.replace("import java.io.File\n", "import com.netbox.app.common.AppFile\n")
    text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(([^)]*)\)\)',
                  r'com.netbox.app.common.TimeFormat.format("\1", \2)', text)
    text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(\)\)',
                  r'com.netbox.app.common.TimeFormat.format("\1", com.netbox.app.common.platformBridge().currentTimeMillis())', text)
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
    return text


def cut_between(text: str, start_marker: str, end_marker: str) -> str:
    a = text.index(start_marker)
    b = text.index(end_marker, a)
    return text[:a] + text[b:]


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


def write(name: str, text: str):
    (DST / name).write_text(text, encoding="utf-8")
    print("wrote", name, len(text.splitlines()), "lines")


# ---------------- DashboardScreen ----------------
t = cleanup((SRC / "DashboardScreen.kt").read_text(encoding="utf-8"))
t = cut_between(t, "            // Card 3: TunHotspot", "        }\n    }\n\n    SuperDialog(")
t = re.sub(r"    SuperDialog\([\s\S]*$", "}\n", t, count=1) if "SuperDialog(" in t[t.index("        }\n    }\n\n    SuperDialog("):] else t
# simpler: cut everything from first SuperDialog to end, then close function braces
idx = t.find("    SuperDialog(")
if idx >= 0:
    t = t[:idx] + "}\n"
for line in [
    "    hasRoot: Boolean?,\n", "    forceNonRootMode: Boolean,\n", "    moduleStatus: RootModuleStatus,\n",
    "    hotspotStatus: HotspotStatus,\n", "    installMessage: String?,\n",
    "    onHotspotAction: (String) -> Unit,\n", "    onInstallModule: () -> Unit,\n",
    "    onUninstallModule: () -> Unit,\n", "    onRestoreRootMode: () -> Unit,\n",
    "    rebootPrompt: Pair<String, String>?,\n", "    onDismissRebootPrompt: () -> Unit,\n",
    "    onRebootDevice: () -> Unit,\n", "    onRefresh: (forceRootRecheck: Boolean) -> Unit,\n",
]:
    t = t.replace(line, "")
t = t.replace("    onRefresh: ", "    onRefresh: () -> Unit,\n    _unused: ") if "    onRefresh: " not in t else t
t = t.replace("    val effectiveRoot = if (forceNonRootMode) false else hasRoot\n", "")
t = t.replace("    var showUninstallConfirm by remember { mutableStateOf(false) }\n", "")
t = t.replace("import com.netbox.app.data.HotspotStatus\n", "")
t = t.replace("import com.netbox.app.data.RootModuleStatus\n", "")
t = t.replace("import com.netbox.app.data.RootFramework\n", "")
t = t.replace("import androidx.activity.compose.rememberLauncherForActivityResult\n", "")
t = t.replace("import androidx.activity.result.contract.ActivityResultContracts\n", "")
write("DashboardScreen.kt", t)

# ---------------- PanelScreen ----------------
t = cleanup((SRC / "PanelScreen.kt").read_text(encoding="utf-8"))
t = t.replace("    hasRoot: Boolean?,\n", "")
t = t.replace("    hotspotStatus: HotspotStatus,\n", "")
t = t.replace("    onStartHotspot: () -> Unit,\n", "")
t = t.replace('val tabs = remember { listOf("Mihomo", "EasyTier", "TunHotspot") }',
              'val tabs = remember { listOf("Mihomo", "EasyTier") }')
t = t.replace("    val lifecycleOwner = LocalLifecycleOwner.current\n", "")
t = t.replace("    val context = LocalContext.current\n", "")
t = t.replace("    var webViewRef by remember { mutableStateOf<WebView?>(null) }\n",
              "    var webViewRef by remember { mutableStateOf<com.netbox.app.ui.components.WebViewController?>(null) }\n")
t = t.replace("    var hsDetail by remember { mutableStateOf<HotspotDetailStatus?>(null) }\n", "")
t = t.replace("    var loadingHs by remember { mutableStateOf(false) }\n", "")
t = t.replace("            wv.evaluateJavascript(js) { result ->", "            wv.evaluateJavascript(js) { result ->")
t = t.replace('if (result != "\\"closed\\"") {', 'if (result != "\\"closed\\"") {')
t = t.replace("                    if (wv.canGoBack()) {\n                        wv.goBack()",
              "                    if (true) {\n                        wv.goBack()")
t = cut_between(t, "    fun loadHotspotDetails(", "    val panelUrl = remember(")
t = cut_between(t, "    val panelUrl = remember(", "    Scaffold(")
t = t.replace("        }\n    }\n\n    Scaffold(", """        }
    }

    val panelUrl = remember(mihomoStatus.controller, mihomoStatus.secret) {
        val base = "http://${mihomoStatus.controller}/ui/zashboard/?hostname=${mihomoStatus.host}&port=${mihomoStatus.port}&http=true"
        if (mihomoStatus.secret.isNotBlank()) "$base&secret=${mihomoStatus.secret}" else base
    }

    Scaffold(""", 1) if "val panelUrl = remember(" not in t else t
# ensure panelUrl defined
if "val panelUrl = remember(" not in t:
    t = t.replace("    Scaffold(\n", """    val panelUrl = remember(mihomoStatus.controller, mihomoStatus.secret) {
        val base = "http://${mihomoStatus.controller}/ui/zashboard/?hostname=${mihomoStatus.host}&port=${mihomoStatus.port}&http=true"
        if (mihomoStatus.secret.isNotBlank()) "$base&secret=${mihomoStatus.secret}" else base
    }

    Scaffold(
""", 1)
t = cut_between(t, "                        AndroidView(", "                        }\n                    }\n                    1 -> {")
t = t.replace("                    1 -> {", """                    1 -> {""", 1)
# insert DashboardWebView at tab 0 running branch
t = t.replace("""                            onClick = onStartMihomo,
                        )
                    }
                    }
                    1 -> {""",
"""                            onClick = onStartMihomo,
                        )
                    } else {
                        com.netbox.app.ui.components.DashboardWebView(
                            url = panelUrl,
                            dark = dark,
                            modifier = Modifier.fillMaxSize().padding(bottom = bottomBarPadding),
                            onController = { webViewRef = it },
                        )
                    }
                    1 -> {""")
t = t.replace("if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))",
              "if (com.netbox.app.common.platformBridge().isForeground())")
t = t.replace("peers = if (hasRoot == true) AppState.backend.getEasyTierPeers() else AppState.backend.getEasyTierPeers(context)",
              "peers = AppState.backend.getEasyTierPeers()")
t = t.replace("routes = if (hasRoot == true) AppState.backend.getEasyTierRoutes() else AppState.backend.getEasyTierRoutes(context)",
              "routes = AppState.backend.getEasyTierRoutes()")
# remove Hotspot tab branch and composable
t = re.sub(r"\n\s+2 -> \{\s*TunHotspotStatusTab\([\s\S]*?\n\s+\}\n\s+\}\n", "\n", t, count=1)
t = remove_fn(t, "TunHotspotStatusTab")
for imp in ["import android.annotation.SuppressLint\n", "import android.net.Uri\n",
            "import android.view.ViewGroup\n", "import android.webkit.WebChromeClient\n",
            "import android.webkit.WebSettings\n", "import android.webkit.WebView\n",
            "import android.webkit.WebViewClient\n", "import androidx.compose.ui.viewinterop.AndroidView\n",
            "import androidx.lifecycle.Lifecycle\n", "import androidx.lifecycle.compose.LocalLifecycleOwner\n",
            "import androidx.compose.ui.platform.LocalContext\n",
            "import com.netbox.app.data.HotspotStatus\n", "import com.netbox.app.data.HotspotDetailStatus\n"]:
    t = t.replace(imp, "")
write("PanelScreen.kt", t)

# ---------------- LogsScreen ----------------
t = cleanup((SRC / "LogsScreen.kt").read_text(encoding="utf-8"))
t = t.replace("    useRoot: Boolean = true,\n", "")
t = t.replace('listOf("Mihomo" to "mihomo", "EasyTier" to "easytier", "Hotspot" to "hotspot", "管理器" to "service")',
              'listOf("Mihomo" to "mihomo", "EasyTier" to "easytier", "管理器" to "service")')
t = t.replace("LaunchedEffect(selectedTab, useRoot)", "LaunchedEffect(selectedTab)")
t = t.replace("LaunchedEffect(autoRefresh, selectedTab, useRoot)", "LaunchedEffect(autoRefresh, selectedTab)")
t = t.replace("if (useRoot) AppState.backend.getLogs(tabs[selectedTab].second, 250) else AppState.backend.getLogs(context, tabs[selectedTab].second, 250)",
              "AppState.backend.getLogs(tabs[selectedTab].second, 250)")
t = t.replace("val res = if (useRoot) AppState.backend.clearLogs(tabs[selectedTab].second) else AppState.backend.clearLogs(context, tabs[selectedTab].second)",
              "val res = AppState.backend.clearLogs(tabs[selectedTab].second)")
t = re.sub(r"val cm = context\.getSystemService\(Context\.CLIPBOARD_SERVICE\) as ClipboardManager\s*\n\s*cm\.setPrimaryClip\(ClipData\.newPlainText\(\"logs\", filteredText\)\)",
           "com.netbox.app.common.platformBridge().copyToClipboard(filteredText)", t)
t = re.sub(r"val res = if \(useRoot\) \{[\s\S]*?\}\s*else \{[\s\S]*?AppState\.backend\.getLogs\(context, tabs\[selectedTab\]\.second, 250\)\s*\}",
           "val res = AppState.backend.getLogs(tabs[selectedTab].second, 250)", t)
t = re.sub(r"val res = if \(useRoot\) \{[\s\S]*?\} else AppState\.backend\.exportLogToDownload\(context, tabs\[selectedTab\]\.second, filteredText\)",
           "val res = AppState.backend.exportLog(tabs[selectedTab].second, filteredText)", t)
t = t.replace("    val context = LocalContext.current\n", "")
for imp in ["import android.content.ClipData\n", "import android.content.ClipboardManager\n",
            "import android.content.Context\n", "import androidx.compose.ui.platform.LocalContext\n",
            "import java.time.OffsetDateTime\n", "import java.time.ZoneId\n", "import java.time.format.DateTimeFormatter\n"]:
    t = t.replace(imp, "")
write("LogsScreen.kt", t)

# ---------------- YamlEditorScreen ----------------
t = cleanup((SRC / "YamlEditorScreen.kt").read_text(encoding="utf-8"))
t = t.replace("    val context = LocalContext.current\n", "")
t = re.sub(r"val cm = context\.getSystemService\(Context\.CLIPBOARD_SERVICE\) as ClipboardManager\s*\n\s*val clip = ClipData\.newPlainText\(\"[^\"]*\",[^\n]*\)\s*\n\s*cm\.setPrimaryClip\(clip\)",
           "com.netbox.app.common.platformBridge().copyToClipboard(content)", t)
t = t.replace("WindowInsets.ime.asPaddingValues().calculateBottomPadding()", "0.dp")
for imp in ["import android.content.ClipData\n", "import android.content.ClipboardManager\n",
            "import android.content.Context\n", "import androidx.compose.ui.platform.LocalContext\n"]:
    t = t.replace(imp, "")
write("YamlEditorScreen.kt", t)

# ---------------- AppsScreen ----------------
t = cleanup((SRC / "AppsScreen.kt").read_text(encoding="utf-8"))
t = t.replace("    val context = LocalContext.current\n", "")
t = t.replace("AppState.backend.getCachedInstalledApps(context).orEmpty()", "com.netbox.app.common.platformBridge().installedApps()")
t = t.replace("AppState.backend.loadInstalledApps(context, forceRefresh = false)", "com.netbox.app.common.platformBridge().installedApps(false)")
t = t.replace("AppState.backend.loadInstalledApps(context, forceRefresh = true)", "com.netbox.app.common.platformBridge().installedApps(true)")
t = t.replace("import androidx.compose.ui.platform.LocalContext\n", "")
# remove app icon Canvas block (Android drawable)
t = re.sub(r"var bmp by remember\(app\.packageName\)[\s\S]*?\n\s*\}", "", t, count=1) if "var bmp by remember(app.packageName)" in t else t
write("AppsScreen.kt", t)
