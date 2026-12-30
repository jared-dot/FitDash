"""Prints which parts of the app to try on emulators, from [emulator] or [emulator: ai scan] in the commit message, as the build's matrix."""
import json, os, re

PARTS = ['app', 'looks', 'glass', 'you', 'food', 'meals', 'data', 'scan', 'ai', 'setup', 'update', 'timer', 'trackers', 'training', 'places', 'alarm', 'upgrade', 'phone']
# Android 13 to 17
ALL = [33, 34, 35, 36, '37.0']
# The timer lives by Android's rules for background work, and those change with every version
VERSIONS = {'timer': ALL, 'phone': ALL}
# Asked for with "wide", and before a release: what people do most, on all of them, and the rest on the oldest that has everything and the newest
WIDE = {'phone': ALL, 'upgrade': ALL, 'timer': ALL, 'alarm': ALL, 'setup': ALL, 'app': ALL, 'glass': [34, 36, '37.0'], 'trackers': [34, 36, '37.0'], 'food': [34, '37.0'], 'training': [34, '37.0'], 'places': [34, '37.0'], 'you': [34, '37.0'], 'looks': [34, '37.0']}

message = os.environ.get('MESSAGE', '')
# Typed in when the workflow is started by hand
if os.environ.get('ASKED'):
    message = f"[emulator: {os.environ['ASKED']}]"
asked = re.search(r'\[emulator(?::([a-z ,]*))?\]', message)
wide = os.environ.get('ALL') == 'true' or bool(asked and 'wide' in (asked[1] or ''))
if os.environ.get('ALL') == 'true' or asked and (asked[1] or '').strip() in ('', 'wide'):
    parts = PARTS
else:
    parts = [p for p in PARTS + ['credits'] if asked and p in re.split('[ ,]+', asked[1])]
print('lint=' + str(wide or parts == PARTS or bool(asked and 'lint' in (asked[1] or ''))).lower())
print('list=' + json.dumps([{'part': p, 'api': api} for p in parts for api in (WIDE if wide else VERSIONS).get(p, [34])]))
