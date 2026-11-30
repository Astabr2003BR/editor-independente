#!/usr/bin/env python3
"""Collect emulator and XML test evidence before emulator teardown."""
import argparse, re, subprocess, xml.etree.ElementTree as ET
from pathlib import Path
OUT=Path("app/build/reports/androidTests/ci-diagnostics")
HOME=str(Path.home())
REDACT=re.compile(r"(?i)(authorization|bearer|token|password|passwd|secret|api[_-]?key)(\s*[:=]\s*|\s+)[^\s,;]+")
def safe(s):
 s=s.replace(HOME,"<RUNNER_HOME>").replace("/home/runner","<RUNNER_HOME>")
 return REDACT.sub(r"\1\2[REDACTED]",s)[:1000000]
def adb(args):
 try:
  p=subprocess.run(["adb",*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,errors="replace",timeout=30)
  return "$ adb " + " ".join(args) + f"\n[exit {p.returncode}]\n" + p.stdout
 except Exception as e: return f"[adb unavailable: {type(e).__name__}: {e}]"
def main():
 ap=argparse.ArgumentParser(); ap.add_argument("--exit-code",type=int,required=True); a=ap.parse_args()
 OUT.mkdir(parents=True,exist_ok=True)
 (OUT/"gradle-exit-code.txt").write_text(f"connectedDebugAndroidTest_exit_code={a.exit_code}\n")
 state="\n".join(adb(x) for x in (["devices","-l"],["get-state"],["shell","getprop","sys.boot_completed"]))
 (OUT/"adb-during-test.txt").write_text(safe(state),encoding="utf-8")
 (OUT/"logcat-during-test.txt").write_text(safe(adb(["logcat","-d","-b","all","-v","threadtime","-t","2000"])),encoding="utf-8")
 files=sorted(Path("app/build/outputs/androidTest-results").rglob("*.xml")); invalid=[]; totals={k:0 for k in ("tests","failures","errors","skipped")}; lines=[f"xml_files={len(files)}"]
 for f in files:
  try:
   root=ET.parse(f).getroot()
   for k in totals: totals[k]+=int(root.attrib.get(k,0) or 0)
   for tc in root.iter("testcase"):
    for tag in ("failure","error"):
     n=tc.find(tag)
     if n is not None: lines.append(f"{tag}: {tc.attrib.get('classname', '')}.{tc.attrib.get('name', '')}: {n.attrib.get('message', '')} {n.text or ''}")
  except Exception as e:
   invalid.append(f"XML parse error {f.name}: {type(e).__name__}: {e}")
   lines.append(invalid[-1])
 lines.insert(1,"totals "+" ".join(f"{k}={v}" for k,v in totals.items()))
 lines.insert(2,"xml_paths="+(", ".join(map(str,files)) if files else "none found"))
 (OUT/"instrumentation-xml-summary.txt").write_text(safe("\n".join(lines)),encoding="utf-8")
 if not files: invalid.append("no Android XML reports")
 if totals["tests"] <= 0 or totals["tests"] <= totals["skipped"]: invalid.append("no executed Android tests")
 if totals["failures"] or totals["errors"]: invalid.append("Android test failures or errors")
 for args, expected in ((["get-state"], "device"), (["shell", "getprop", "sys.boot_completed"], "1")):
  try:
   p=subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace", timeout=30)
   if p.returncode != 0 or p.stdout.strip() != expected: invalid.append("ADB or emulator not ready: " + " ".join(args))
  except Exception as e: invalid.append("ADB check failed: " + type(e).__name__)
 if invalid:
  print("Invalid Android diagnostics: " + "; ".join(invalid))
  raise SystemExit(1)
 print(f"Diagnostics validated before emulator teardown; gradle exit={a.exit_code}, XML files={len(files)}, tests={totals['tests']}, skipped={totals['skipped']}")
if __name__=="__main__": main()
