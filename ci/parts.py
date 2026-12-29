"""Prints which parts of the app to try on emulators, from [emulator] or [emulator: ai scan] in the commit message, as the build's matrix."""
import json, os, re

PARTS = ['app', 'looks', 'glass', 'food', 'meals', 'data', 'scan', 'ai', 'setup', 'update', 'timer', 'trackers', 'training', 'places', 'alarm']
# The timer lives by Android's rules for background work, and those change with every version
VERSIONS = {'timer': [33, 34, 35, 36]}

message = os.environ.get('MESSAGE', '')
# Typed in when the workflow is started by hand
if os.environ.get('ASKED'):
    message = f"[emulator: {os.environ['ASKED']}]"
asked = re.search(r'\[emulator(?::([a-z ,]*))?\]', message)
if os.environ.get('ALL') == 'true' or asked and not (asked[1] or '').strip():
    parts = PARTS
else:
    parts = [p for p in PARTS + ['credits'] if asked and p in re.split('[ ,]+', asked[1])]
print('list=' + json.dumps([{'part': p, 'api': api} for p in parts for api in VERSIONS.get(p, [34])]))
