"""The same round on every Android from 13 to 17: every page, every look, and everything a phone can say no to."""
import phone
from phone import *

LOOKS = (('GTA 6', 'Dark'), ('Swiss Editorial', 'Light'), ('Swiss Editorial', 'Dark'), ('Warm Paper', 'Light'), ('Warm Paper', 'Dark'), ('Material You', 'Light'), ('Material You', 'Dark'), ('Liquid Glass', 'Light'), ('Liquid Glass', 'Dark'))


def system_bars():
    """Where Android's own bar at the top ends and the one at the bottom starts, in the checks' pixels."""
    size = [int(x) for x in re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1]]
    dump = sh('dumpsys window')
    # Android 13 calls them something else than the later ones
    tops = [int(b) for b in re.findall(r'type=(?:ITYPE_STATUS_BAR|statusBars)[ ,][^\n]*?frame=\[\d+,0\]\[\d+,(\d+)\]', dump)]
    lows = [int(b) for b in re.findall(r'type=(?:ITYPE_NAVIGATION_BAR|navigationBars)[ ,][^\n]*?frame=\[\d+,(\d+)\]', dump) if int(b) > size[1] // 2]
    return round(max(tops or [0]) * phone.scale), round(min(lows or [size[1]]) * phone.scale)


def pictures(start, count=7):
    """Starts something and takes pictures of the first moments, as the share of nearly white pixels in each."""
    sh(f'rm -f /sdcard/first*.png; {start}; for i in $(seq 1 {count}); do screencap -p /sdcard/first$i.png; done')
    white = []
    for i in range(1, count + 1):
        raw = subprocess.run(['adb', 'exec-out', f'cat /sdcard/first{i}.png'], capture_output=True).stdout
        try:
            img = Image.open(io.BytesIO(raw)).convert('L').resize((54, 120))
        except Exception:
            continue
        white.append(round(sum(1 for p in img.getdata() if p > 225) / (54 * 120), 2))
    return white


START = f'am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PKG}/.MainActivity'


def every_look():
    """Each look, light and dark: its own ground, nothing under Android's bars, no white flash, and the same after a while in the background."""
    sh('cmd uimode night no')
    fresh()
    for label, mode in LOOKS:
        name = f'{label}, {mode}'
        if label == 'Liquid Glass' and phone.scale == 1:
            small()
        tap('Settings')
        up()
        tap('Appearance')
        tap(label)
        if label != 'GTA 6':
            tap(mode)
        time.sleep(1)
        back()
        back()
        time.sleep(1)
        up()
        dark = mode == 'Dark'
        light = ground()
        expect(light < 60 if dark else light > 200, f'{name}: the right ground, {light}')
        top, low = system_bars()
        seen = [x for x in nodes() if x[0]]
        expect(top > 0 and min(x[5][1] for x in seen) >= top, f"{name}: nothing is under the bar at the top ({min(x[5][1] for x in seen)} and {top})")
        tab = next((x for x in seen if x[0] == 'Health' and x[3] > 1900), None)
        if label == 'GTA 6':
            expect(not tab, f'{name}: has no bar at the bottom')
        else:
            expect(tab and tab[5][3] <= low, f'{name}: the tabs are above the bar at the bottom ({tab and tab[5][3]} and {low})')
        shot(f"70_{label.split()[0].lower()}_{mode.lower()}", log=True)
        # Away and back, and then a cold start. Android itself is light here, so anything it draws for a dark look would flash.
        pid = sh(f'pidof {PKG}').strip()
        sh('input keyevent 3')
        time.sleep(1.5)
        white = pictures(START, 5)
        expect(not dark or max(white[1:] or [1]) < 0.5, f'{name}: coming back shows no white screen: {white}')
        expect(sh(f'pidof {PKG}').strip() == pid and find('Settings'), f'{name}: and the app is where it was')
        sh(f'am force-stop {PKG}')
        time.sleep(1)
        white = pictures(START)
        expect(not dark or max(white) < 0.5, f'{name}: starting shows no white screen: {white}')
        time.sleep(4)
        light = ground()
        expect(find('Settings') and (light < 60 if dark else light > 200), f'{name}: and it is still that look, {light}')
    alive('the looks')
    # Android changing its own mind, with a look that is set
    sh('cmd uimode night yes')
    time.sleep(3)
    light = ground()
    expect(find('Settings') and light < 60, f'Android going dark closes nothing: {light}')
    sh('cmd uimode night no')
    time.sleep(3)
    sh('wm size reset; wm density reset')
    phone.scale = 1.0
    time.sleep(4)
    fresh()
    tap('Settings')
    up()
    tap('Appearance')
    tap('Swiss Editorial')
    time.sleep(1)
    alive('changes of the system')


def every_page(tabs):
    """Every part of every tab, an exercise with its history, and every page of Settings."""
    fresh()
    for tab, names in tabs:
        tap_last(tab)
        time.sleep(1.2)
        for name in names:
            up()
            open_tab(name)
            time.sleep(1.5)
            expect(lit(name), f'{tab}, {name} opens')
            shot(f'71_{tab.lower()}_{name.lower()}')
            # And away and back from right there
            sh('input keyevent 3')
            time.sleep(0.8)
            sh(START)
            time.sleep(1.5)
            expect(lit(name), f'{tab}, {name} is still open after a moment away')
            alive(f'{tab}, {name}')
    tap_last('Home')
    up()
    tap('Settings')
    rows = ('Goals & Body', 'Workouts', 'Food', 'Appearance', 'Notifications', 'AI & Coach', 'Apps & Devices', 'Sleep & Bedtime', 'Alarms', 'Backup & Sync', 'Updates & Setup', 'Credits & Support')
    for row in rows:
        up()
        tap(row)
        time.sleep(1)
        expect(find(row) and not find('Back to dashboard'), f'Settings, {row} opens')
        alive(f'Settings, {row}')
        back()
        time.sleep(0.6)
    back()


def saying_no():
    """Notifications, alarms and health data that were refused, taken back, or were never there. The app says so and goes on."""
    sh(f'pm revoke {PKG} android.permission.POST_NOTIFICATIONS')
    fresh()
    tap('Rest')
    time.sleep(1.5)
    if find('Don’t allow') or find("Don't allow"):
        tap('Don’t allow' if find('Don’t allow') else "Don't allow", scroll=False)
        time.sleep(1.5)
    alive('a rest without notifications')
    expect('rest_ends' in sh(f'cat {DATA}/shared_prefs/settings.xml'), 'a rest runs without notifications')
    sh(f'am broadcast -n {PKG}/.RestReceiver -a com.example.fitdash.REST_STOP')
    time.sleep(1.5)

    # An alarm is set, survives a restart of the phone, and rings without notifications and without the right to fill the screen
    fresh()
    card('Sleep')
    tap('Alarms, none is on')
    time.sleep(1.2)
    tap('Add an alarm', scroll=False)
    time.sleep(1.2)
    tap('Save', scroll=False)
    time.sleep(1.5)
    # It asks once more, because an alarm can't show itself without them
    if find('Don’t allow'):
        tap('Don’t allow', scroll=False)
        time.sleep(1)
    expect(sql('SELECT count(*) FROM WakeAlarm WHERE active=1') == '1' and f'{PKG}.WAKE' in sh('dumpsys alarm'), 'an alarm is set')
    shot('72_alarm', log=True)
    waiting = lambda: len(re.findall(r'tag=\*walarm\*:[^\n]*WAKE', sh('dumpsys alarm')))
    # A restart of the phone, as far as the app can tell: its alarms are gone, and Android says that it has started
    sh(f'am force-stop {PKG}')
    time.sleep(1)
    gone = waiting()
    sh(f'am broadcast -a android.intent.action.BOOT_COMPLETED --include-stopped-packages -p {PKG}')
    time.sleep(4)
    expect(waiting() > gone, f'and it is set again after a restart of the phone: {gone}, then {waiting()}')
    if api() >= 34:
        sh(f'cmd appops set {PKG} USE_FULL_SCREEN_INTENT deny')
    fresh()
    tap('Settings')
    tap('Alarms')
    time.sleep(1)
    alive('the alarms without notifications')
    shot('72_alarm_refused', log=True)
    tap('7:00 am', scroll=False)
    time.sleep(1.2)
    tap('Test Alarm')
    time.sleep(4)
    alive('an alarm without notifications')
    shot('72_alarm_rings', log=True)
    expect('WakeService' in sh(f'dumpsys activity services {PKG}'), 'an alarm rings without them')
    sh(f'am force-stop {PKG}')
    sql('DELETE FROM WakeAlarm')
    remove = "s/<string name=\\\"wake_now\\\">[^<]*<\\/string>//"
    sh(f"sed -i '{remove}' {DATA}/shared_prefs/settings.xml")
    if api() >= 34:
        sh(f'cmd appops set {PKG} USE_FULL_SCREEN_INTENT default')

    # Health data: never allowed, or not there at all
    fresh()
    settings_page('Health Connect')
    if api() < 34:
        expect(shows('Health Connect is unavailable', False), 'a phone without Health Connect is told so')
    else:
        expect(shows('Disconnected', False) and shows('Connect Health Connect'), 'health data that was never allowed is asked for')
    alive('Health Connect')
    fresh()
    settings_page('RingConn')
    time.sleep(1.5)
    ring = texts()
    expect(any("isn't available on this phone" in x if api() < 34 else 'Nothing from RingConn yet' in x for x in ring), f'RingConn says how it is: {ring[:6]}')
    up()
    if find('Sync Now'):
        tap('Sync Now', scroll=False)
        time.sleep(3)
    alive('syncing RingConn with nothing allowed')
    fresh()
    # Pulled down to refresh
    sh('input swipe 540 700 540 1900 500')
    time.sleep(3)
    alive('a refresh with nothing allowed')
    # What runs in the background
    # From Android 14 on, a job can have the name of whoever made it in front of its number
    jobs = sorted(set(re.findall(rf'JOB (?:([\w.]+):)?#?\w+/(-?\d+): \w+ {re.escape(PKG)}/', sh('dumpsys jobscheduler'))))
    for space, job in jobs:
        print('note:', sh(f"cmd jobscheduler run -f {'-n ' + space if space else ''} {PKG} {job}").strip())
    time.sleep(6)
    print(f'note: ran {len(jobs)} background jobs: {jobs}')
    if not jobs:
        print('\n'.join(x for x in sh('dumpsys jobscheduler').splitlines() if PKG in x)[:1500])
    alive('the background jobs')
    # Allowed, and taken back while the app is open
    if api() >= 34:
        for p in ('READ_STEPS', 'READ_SLEEP', 'READ_RESTING_HEART_RATE'):
            sh(f'pm grant {PKG} android.permission.health.{p}')
        fresh()
        time.sleep(3)
        alive('health data that is allowed')
        for p in ('READ_STEPS', 'READ_SLEEP'):
            sh(f'pm revoke {PKG} android.permission.health.{p}')
        time.sleep(2)
        # Android closes an app when it takes something back
        launch()
        time.sleep(3)
        expect(find('Settings'), 'it opens again after some of it was taken back')
        alive('health data that was taken back')
    sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')


def no_trouble():
    """Nothing in Android's own books about this app hanging or falling over."""
    hung = [x for x in sh('logcat -b events -d').splitlines() if 'am_anr' in x and PKG in x]
    expect(not hung, f'the app never hung: {hung[:3]}')
    log = [x for x in sh(f'ls {DATA}/files/crashes 2>/dev/null').split() if x.endswith('.crash')]
    if log:
        print(sh(f'cat {DATA}/files/crashes/*.crash')[:3000])
    expect(not log, f"and its own crash log is empty: {log}")
