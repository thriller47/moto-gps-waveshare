"""Run with python3 test_mn11.py on Linux, without a device."""
import base64
from pathlib import Path
import subprocess
import tempfile

script = Path(__file__).with_name("mn09.ps1").read_text().split("$script=@'\n")[1].split("\n'@")[0]
payload = base64.b64encode(script.encode()).decode()
with tempfile.TemporaryDirectory() as root:
    def run(action, success):
        result = subprocess.run(["sh", "-c", f"echo {payload} | base64 -d | sh -s -- {action}"], cwd=root)
        assert (result.returncode == 0) == success, action

    live = Path(root, "files/maps/.osm_packages")
    held = Path(root, "files/.mn11-packages")
    live.mkdir(parents=True)
    run("Isola", False)
    name = "test italia.MotoMap.ZIP"
    (live / name).write_bytes(b"fixture")
    run("Isola", True)
    assert not live.exists() and (held / name).read_bytes() == b"fixture"
    run("Isola", False)
    live.mkdir()
    run("Ripristina", False)
    assert (held / name).read_bytes() == b"fixture"
    live.rmdir()
    run("Ripristina", True)
    run("Ripristina", True)
    assert not held.exists() and (live / name).read_bytes() == b"fixture"
    held.symlink_to(live)
    run("Isola", False)
    print("PASS MN11 archive isolation and restore")


# Static regression guard for the Stato dispatch on Linux (PowerShell/ADB
# device smoke remains required). Extract the actual installed-version regex.
import re
source = Path(__file__).with_name("mn09.ps1").read_text()
state = source.split("    'Stato' {", 1)[1]
match = re.search(r"\$versionMatch=\[regex\]::Match\([^\n]*, '([^']+)'\)", state)
assert match, "Stato must validate the current MN version"
pattern = re.compile(match.group(1))
for version in ("MN10", "MN11", "MN12", "MN13"):
    found = pattern.search(f"versionName=1.0-{version}-C7b6.5")
    assert found and found.group(1) == version
assert pattern.search("versionName=1.0-MN13").group(1) == "MN13"
assert not pattern.search("versionName=1.0-MN130")
assert not pattern.search("versionName=1.0-C7b6.5")
assert "$start.version -ne $versionMatch.Groups[1].Value" in state
assert "pidof com.motogps.android" in state
assert "-notcontains [string]$start.pid" in state
assert state.index("pidof com.motogps.android") < state.index("'tail','-n','1'")
print("PASS MN10–MN13 Stato version and stale PID guard (static)")
