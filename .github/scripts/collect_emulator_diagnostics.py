#!/usr/bin/env python3
"""Bounded, redacted Android emulator diagnostics for CI."""
import os
import platform
import re
import subprocess
import sys
from pathlib import Path

OUT = Path("diagnostics/android-emulator")
MAX_TOTAL = 5 * 1024 * 1024
MAX_FILE = 1024 * 1024
HOME = str(Path.home())
REDACT = re.compile(r"(?i)(authorization|bearer|token|password|passwd|secret|api[_-]?key)(\s*[:=]\s*|\s+)[^\s,;]+")

def clean(text):
    text = text.replace(HOME, "<RUNNER_HOME>").replace("/home/runner", "<RUNNER_HOME>")
    return REDACT.sub(r"\1\2<REDACTED>", text)

def run(args, timeout=15, env=None):
    try:
        p = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           text=True, errors="replace", timeout=timeout, env=env)
        return f"$ {' '.join(args)}\n[exit {p.returncode}]\n" + p.stdout[:200000]
    except Exception as e:
        return f"$ {' '.join(args)}\n[unavailable: {type(e).__name__}: {e}]\n"

def write_limited(name, text):
    OUT.mkdir(parents=True, exist_ok=True)
    existing = sum(p.stat().st_size for p in OUT.glob("*") if p.is_file())
    data = clean(text).encode("utf-8", "replace")
    if existing >= MAX_TOTAL:
        return
    data = data[:min(MAX_FILE, MAX_TOTAL - existing)]
    (OUT / name).write_bytes(data)

def host_snapshot(label):
    parts = [f"phase={label}", f"os={platform.system()} {platform.release()}",
             f"arch={platform.machine()}", f"python={platform.python_version()}",
             f"runner_os={os.getenv('RUNNER_OS', 'unset')}",
             f"runner_arch={os.getenv('RUNNER_ARCH', 'unset')}"]
    cpu = Path('/proc/cpuinfo')
    flags = set()
    if cpu.exists():
        for line in cpu.read_text(errors='replace').splitlines():
            if line.lower().startswith('flags'):
                flags.update(line.split(':', 1)[-1].split())
                break
    parts += [f"cpu_virtualization_flags={'vmx' if 'vmx' in flags else ''} {'svm' if 'svm' in flags else ''}".strip(),
              f"/dev/kvm_exists={Path('/dev/kvm').exists()}"]
    if Path('/dev/kvm').exists():
        try:
            st = Path('/dev/kvm').stat()
            parts.append(f"/dev/kvm_mode={st.st_mode & 0o777:o}")
        except OSError:
            pass
    parts.append(run(['adb', 'version']))
    parts.append(run(['emulator', '-version']))
    parts.append(run(['adb', 'devices', '-l']))
    parts.append(run(['ps', '-eo', 'pid,comm,%cpu,%mem']))
    return '\n'.join(parts)

def collect_avd_logs():
    candidates = []
    avd = Path.home() / '.android' / 'avd'
    if avd.exists():
        for p in avd.rglob('*'):
            if p.is_file() and (p.suffix.lower() in {'.log'} or p.name.lower() in {'adb.log'}):
                candidates.append(p)
                if len(candidates) >= 5:
                    break
    adb_log = Path.home() / '.android' / 'adb.log'
    if adb_log.is_file() and adb_log not in candidates:
        candidates.append(adb_log)
    for i, p in enumerate(candidates):
        try:
            raw = p.read_bytes()[-MAX_FILE:]
            write_limited(f'emulator-adb-log-{i+1}.txt', f"source={p.name}\n" + raw.decode('utf-8', 'replace'))
        except OSError as e:
            write_limited(f'emulator-adb-log-{i+1}-error.txt', f"read failed: {type(e).__name__}")

def main():
    phase = sys.argv[1] if len(sys.argv) > 1 else 'post'
    OUT.mkdir(parents=True, exist_ok=True)
    write_limited(f'{phase}-host-status.txt', host_snapshot(phase))
    if phase == 'post':
        write_limited('adb-transport-trace.txt', run(['adb', 'devices', '-l'], env={**os.environ, 'ADB_TRACE': 'transport,sockets'}))
        write_limited('adb-state.txt', run(['adb', 'get-state']) + run(['adb', 'shell', 'getprop', 'sys.boot_completed']))
        write_limited('emulator-logcat-tail.txt', run(['adb', 'logcat', '-d', '-b', 'all', '-v', 'threadtime', '-t', '1500'], timeout=25))
        collect_avd_logs()
    write_limited('collection-status.txt', f"phase={phase}\ncollection completed; each source and total output are bounded; sensitive key-like values and runner-home paths are redacted.\n")

if __name__ == '__main__':
    main()
