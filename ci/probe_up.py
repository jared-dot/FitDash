"""Opens an older release on one of its pages, installs the new one over it like the updater does, and opens that from the launcher."""
import sys, time
from phone import *

new, olds = sys.argv[1], sys.argv[2:]


def start():
    sh(f'am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PKG}/.MainActivity')
    time.sleep(7)


def crash():
    out = adb('logcat', '-b', 'crash', '-d')
    if f'Process: {PKG}' not in out:
        return None
    lines = [x.split('E AndroidRuntime: ')[-1] for x in out.splitlines() if 'AndroidRuntime' in x]
    return '\n'.join(x for i, x in enumerate(lines) if i < 10 or 'Caused by' in x or PKG in x)[:2500]


boot()
# Without a network, no update is offered on top of the page
sh('svc wifi disable; svc data disable; settings put global airplane_mode_on 1')
for old in olds:
    adb('uninstall', PKG); time.sleep(4)
    print(f'##### {old}', adb('install', old).strip()[-40:], flush=True)
    start(); skip_setup(); time.sleep(1.5)
    tabs = [x[0] for x in nodes() if x[3] > 2100 and x[0]] or ['Home']
    print('tabs', tabs, flush=True)
    spots = [[t] for t in dict.fromkeys(tabs)] + ([['Food', 'Plan'], ['Food', 'Recipes'], ['Workouts', 'Programs']] if '1.1.0' in old else []) + [['Settings']]
    for spot in spots:
        adb('uninstall', PKG); time.sleep(4)
        adb('install', old); start(); skip_setup(); time.sleep(1)
        for i, s in enumerate(spot):
            if i and spot[0] != 'Settings': open_tab(s)
            else: tap(s, scroll=False)
            time.sleep(1.2)
        at = [x[0][:30] for x in nodes() if x[0]][:9]
        sh('input keyevent HOME'); time.sleep(3)
        adb('logcat', '-b', 'crash', '-c')
        ok = 'Success' in adb('install', '-r', new)
        start()
        one = crash(); up = sh(f'pidof {PKG}').strip()
        adb('logcat', '-b', 'crash', '-c')
        start()
        two = crash()
        print(f'{"CRASH" if one else "ok"} {old} {spot} at {at} installed {ok}, running {bool(up)}; second start: {"CRASH AGAIN" if two else "opens"} {[x[0] for x in nodes() if x[0]][:5]}', flush=True)
        if one: print(one, flush=True)
