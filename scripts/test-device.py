#!/usr/bin/env python3
"""Run debug-only Android device checks and retain the actual output."""
import argparse
import os
from pathlib import Path
import re
import subprocess
import sys

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('-s', '--serial', default=os.environ.get('ADB_SERIAL'))
parser.add_argument('--phases', nargs='+', choices=['core', 'alarm', 'daily', 'model', 'ui', 'reminder_lifecycle', 'reminder_snapshot', 'import_deletion', 'daily_clock', 'daily_clock_restore', 'platform_status'],
                    default=['core', 'alarm', 'daily', 'model', 'ui'])
parser.add_argument('--report', default='artifacts/device-tests.log')
args = parser.parse_args()
adb = ['adb'] + (['-s', args.serial] if args.serial else [])
report = Path(args.report)
report.parent.mkdir(parents=True, exist_ok=True)
parts = []
for phase in args.phases:
    print(f'Running {phase}…', flush=True)
    try:
        run = subprocess.run(adb + ['shell', 'am', 'instrument', '-r', '-w', '-e', 'phase', phase,
                                   'cn.edu.ustc.scheduler/.DeviceChecks'],
                             text=True, encoding='utf-8', errors='replace', capture_output=True, timeout=1000 if phase == 'daily_clock' else 240 if phase in ('ui', 'reminder_lifecycle') else 120 if phase == 'reminder_snapshot' else 70)
        output = run.stdout + run.stderr
        parts.append(f'[{phase}]\n{output}')
        report.write_text('\n'.join(parts), encoding='utf-8')
        print(output, flush=True)
        if (run.returncode or 'FAIL' in output or 'PASS' not in output
                or not re.search(r'^INSTRUMENTATION_CODE:\s*-1\s*$', output, re.M)):
            raise RuntimeError(f'{phase} failed; see {report}')
    except (subprocess.TimeoutExpired, OSError, RuntimeError) as error:
        print(f'FAIL: {error}', file=sys.stderr)
        sys.exit(1)
print('PASS: all requested device checks. Real chat messages and a real model endpoint remain separate checks.')
