"""The released app on a screen like a Galaxy S26 Ultra's, with thousands of random taps. Prints every crash of the app with its trace."""
import re, sys, time
from phone import *
import check

apk, conf = sys.argv[1], sys.argv[2]
CONF = {
    'qhd3': ('1440x3120', 560, 1.0, True), 'qhdbig': ('1440x3120', 640, 1.5, True), 'fhd3': ('1080x2340', 450, 1.1, True), 'huge': ('1440x3120', 560, 2.0, False), 'plain': ('1080x2340', 420, 1.0, False),
}
size, density, font, three = CONF[conf.split('-')[0]]
glass = 'glass' in conf


def crash(where):
    out = adb('logcat', '-b', 'crash', '-d')
    adb('logcat', '-b', 'crash', '-c')
    hit = f'Process: {PKG}' in out or f'>>> {PKG} <<<' in out
    if hit:
        lines = [re.sub(r'^.*?AndroidRuntime: |^.*? F DEBUG +: ', '', x) for x in out.splitlines()]
        print(f'CRASH at {where}\n' + '\n'.join(x for i, x in enumerate(lines) if i < 45 or 'Caused by' in x or PKG in x)[:5000], flush=True)
    return hit


boot()
sh(f'wm size {size}; wm density {density}; settings put system font_scale {font}')
sh('cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.' + ('threebutton' if three else 'gestural'))
sh('svc wifi disable; svc data disable')
time.sleep(6)
print(sh('wm size; wm density; settings get secure navigation_mode'), adb('install', '-g', apk).strip()[-20:], flush=True)
adb('logcat', '-b', 'crash', '-c')
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(8)
print('opened:', [x[0][:30] for x in nodes() if x[0]][:8], flush=True)
n = int(crash('first start'))
# Random taps through the guide, then through the app with data in it
sh(f'monkey -p {PKG} --pct-syskeys 0 --pct-appswitch 0 --pct-majornav 0 -s 7 --throttle 90 --ignore-crashes --ignore-timeouts --ignore-security-exceptions 1200 >/dev/null 2>&1')
n += crash('the setup guide')
sh(f'am force-stop {PKG}'); sh(f'pm clear {PKG}'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(6)
skip_setup()
try: check.seed()
except Exception as e: print('seed', e)
n += crash('seeding')
if glass:
    try:
        settings_page('Appearance') if 'Appearance' not in HUBS else (tap('Settings'), tap('Appearance')); time.sleep(1); tap('Liquid Glass'); time.sleep(3)
    except Exception as e: print('glass', e)
    n += crash('turning on glass')
for seed in range(1, 6):
    sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(5)
    n += crash(f'start before {seed}')
    out = sh(f'monkey -p {PKG} --pct-syskeys 2 --pct-appswitch 1 --pct-majornav 5 --pct-rotation 1 -s {seed} --throttle 70 --ignore-crashes --ignore-timeouts --ignore-security-exceptions 3500 2>&1 | tail -3')
    n += crash(f'random taps {seed}')
    print('seed', seed, 'done', flush=True)
print('CRASHES', n)
sys.exit(1 if n else 0)
