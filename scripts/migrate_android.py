#!/usr/bin/env python3
"""Migrate Android-specific sources to androidMain, removing Root & Hotspot."""
from pathlib import Path
import re

SRC = Path("E:/mihomo/NetBox-main/app/src/main/java/com/netbox/app")
DST = Path("E:/mihomo/NetBox-KMP/composeApp/src/androidMain/kotlin/com/netbox/app")


def write(rel: str, text: str):
    p = DST / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    print("wrote", rel)


# --- VPN service & EasyTier manager: nearly unchanged (already non-root) ---
for rel in ["vpn/NetBoxVpnService.kt", "vpn/LocalEasyTierManager.kt"]:
    write(rel, (SRC / rel).read_text(encoding="utf-8"))

# --- BootReceiver: remove Root module branch ---
t = (SRC / "vpn/BootReceiver.kt").read_text(encoding="utf-8")
t = t.replace("import com.netbox.app.backend.RootBackend\n", "")
t = t.replace("import com.netbox.app.data.RootShell\n", "")
a = t.index("        val forceNonRoot =")
b = t.index("        if (mihomoSettings.bootAutoStart", a) if "        if (mihomoSettings.bootAutoStart" in t[a:] else None
if b is None:
    # inspect structure: keep body after root check
    t = re.sub(r"\s*val forceNonRoot =[\s\S]*?\n        \}\n", "\n", t, count=1)
else:
    t = t[:a] + t[b:]
write("vpn/BootReceiver.kt", t)

# --- QS tiles: remove Root branches ---
for rel in ["tile/MihomoTileService.kt", "tile/EasyTierTileService.kt"]:
    t = (SRC / rel).read_text(encoding="utf-8")
    t = t.replace("import com.netbox.app.backend.RootBackend\n", "")
    t = t.replace("import com.netbox.app.data.RootShell\n", "")
    t = re.sub(r"    private suspend fun isEffectiveRoot\(\): Boolean \{[\s\S]*?\n    \}\n", "", t)
    t = re.sub(r"\s*if \(isEffectiveRoot\(\)\) \{[\s\S]*?\n            \} else \{", "", t)
    # flatten remaining braces where else-block was opened
    t = t.replace("            }\n                ", "                ")
    write(rel, t)

# --- LocalBackend: Android-only implementation, strip hotspot, use AndroidNetworkPrefs ---
t = (SRC / "backend/LocalBackend.kt").read_text(encoding="utf-8")
t = t.replace("import com.netbox.app.data.ShellResult\n", "")
t = t.replace("NetworkPrefs.", "AndroidNetworkPrefs.")
t = t.replace("            hotspotAllowEt = false,\n", "")
t = t.replace('        "hotspot" -> File(logsDir(context), "hotspot.log")\n', "")
t = t.replace('        if (target == "hotspot") return@withContext "(标准模式不支持 TunHotspot)"\n', "")
t = t.replace('    private fun hotspotConfigFile(context: Context): File = File(baseDir(context), "hotspot/config.json")\n', "")
t = t.replace('            appendLine("hotspot_allow_et=${e.hotspotAllowEt}")\n', "")
t = re.sub(r"\n\s*if \(options\.includeSettingsAndHotspot\) \{[\s\S]*?\n\s*\}\n", "\n", t, count=1)
t = re.sub(r"\n\s*relPath == \"hotspot/config.json\" -> \{[\s\S]*?\n\s*\}\n", "\n", t, count=1)
write("backend/AndroidLocalBackend.kt", t.replace("object LocalBackend", "object AndroidLocalBackend"))
