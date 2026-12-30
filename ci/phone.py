"""Drives an Android emulator over adb: find things on screen by their text, tap them, take screenshots."""
import base64, html, io, os, re, subprocess, time
from PIL import Image

PKG = 'com.example.fitdash'
DATA = f'/data/data/{PKG}'
DB = f'{DATA}/databases/workouts.db'
problems = []


def adb(*args):
    r = subprocess.run(['adb', *args], capture_output=True, text=True)
    return r.stdout + r.stderr


# The checks count in the 1080 x 2400 pixels of the emulator's screen, also after small() has made it smaller
scale = 1.0


def sh(command):
    if scale != 1:
        # A swipe ends with its duration, which stays as it is
        command = re.sub(r'input (tap|swipe|motionevent [A-Z]+)((?: \d+){2,4})', lambda m: f'input {m[1]} ' + ' '.join(str(round(int(n) / scale)) for n in m[2].split()), command)
    return subprocess.run(['adb', 'shell', command], capture_output=True, text=True).stdout


def small():
    """The same layout with less than half the pixels. An emulator has no graphics chip, and real glass is a lot of work for every one of them."""
    global scale
    sh('wm size 720x1600; wm density 280')
    scale = 1.5
    time.sleep(4)


def fail(what):
    print('FAILED:', what, flush=True)
    problems.append(what)


def expect(ok, what):
    print('ok:', what, flush=True) if ok else fail(what)


def shot(name, log=False):
    """With `log`, the picture is also in the job's log as text, for whoever can't open the artifact."""
    time.sleep(0.8)
    raw = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout
    image = Image.open(io.BytesIO(raw)).convert('RGB')
    os.makedirs('screenshots', exist_ok=True)
    image.resize((540, image.height * 540 // image.width)).save(f'screenshots/{name}.png')
    if log or os.environ.get('SHOTS_IN_LOG'):
        small = io.BytesIO()
        image.resize((432, image.height * 432 // image.width)).save(small, 'JPEG', quality=72)
        text = base64.b64encode(small.getvalue()).decode()
        print(f'@@SHOT {name}')
        for i in range(0, len(text), 4000):
            print('@@' + text[i:i + 4000])
        print('@@END', flush=True)


def nodes():
    """Everything on screen as (text, description, x, y, class, bounds, selected)."""
    dump = ''
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml')
        dump = sh('cat /sdcard/u.xml')
        # The emulator's own launcher sometimes hangs and asks whether to wait for it
        wait = "isn't responding" in html.unescape(dump) and re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]', dump)
        if wait:
            a = [int(x) for x in wait.groups()]
            sh(f'input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}')
            time.sleep(4)
            continue
        if '<node' in dump:
            break
        time.sleep(1)
    found = []
    for m in re.finditer(r'<node [^>]*>', dump):
        a = dict(re.findall(r'([\w-]+)="([^"]*)"', m.group(0)))
        l, t, r, b = (round(int(n) * scale) for n in re.findall(r'\d+', a['bounds']))
        found.append((html.unescape(a.get('text', '')), html.unescape(a.get('content-desc', '')), (l + r) // 2, (t + b) // 2, a.get('class', ''), (l, t, r, b), a.get('selected') == 'true'))
    return found


def texts():
    return [x[0] or x[1] for x in nodes() if x[0] or x[1]]


def find(text, exact=True, n=0):
    hits = [x for x in nodes() if (text in (x[0], x[1]) if exact else (text in x[0] or text in x[1]))]
    return hits[n] if len(hits) > n else None


def lit(name):
    """Whether this part of a tab, or this choice, is the one that's open. The parts have no title, so this is how to tell where the app is."""
    return any(x[0] == name and x[6] for x in nodes())


def chip(name):
    """The same for a chip, which is selected as a whole, with its words inside."""
    seen = nodes()
    return any(x[0] == name and any(y[6] and y[5][0] <= x[2] <= y[5][2] and y[5][1] <= x[3] <= y[5][3] for y in seen) for x in seen)


def open_tab(name):
    """Opens a part of a tab from the row at the very top. The same word can be on a card further down."""
    hits = sorted((x for x in nodes() if x[0] == name), key=lambda x: x[3])
    if not hits:
        return fail(f'no part called "{name}"')
    touch(hits[0][2], hits[0][3])


def touch(x, y):
    sh(f'input tap {x} {y}')
    time.sleep(0.9)


def tap(text, exact=True, n=0, scroll=True):
    before, still = None, 0
    for _ in range(70):
        seen = nodes()
        hits = [x for x in seen if (text in (x[0], x[1]) if exact else (text in x[0] or text in x[1]))]
        hit = hits[n] if len(hits) > n else None
        # Something that lies under the bar at the bottom has to come up first
        bar = next((x[5][1] for x in seen if x[0] == 'Health' and x[3] > 1900), None)
        if hit and scroll and bar and hit[3] > bar - 90 and hit[0] not in ('Home', 'Food', 'Workouts', 'Progress', 'Health') and still < 3:
            still += 1
            sh('input swipe 540 1500 540 1050 450')
            time.sleep(0.6)
            continue
        if hit:
            touch(hit[2], hit[3])
            return True
        now = texts()
        still = still + 1 if now == before else 0
        before = now
        # A swipe can land on something that takes it, so the page has only ended once a few did nothing
        if not scroll or still == 3:
            break
        sh('input swipe 540 1700 540 1000 450')
        time.sleep(0.6)
    fail(f'nothing to tap called "{text}", on screen: {texts()[:40]}')
    return False


def tap_last(text):
    """For a button whose label also appears higher up."""
    hits = [x for x in nodes() if text in (x[0], x[1])]
    if not hits:
        return fail(f'no "{text}" to tap')
    touch(hits[-1][2], hits[-1][3])
    return True


def shows(text, scroll=True):
    """True once the text is on screen, scrolling down to look for it."""
    before, still = None, 0
    while True:
        if find(text, False):
            return True
        now = texts()
        still = still + 1 if now == before else 0
        before = now
        if not scroll or still == 3:
            return False
        sh('input swipe 540 1700 540 1000 450')
        time.sleep(0.6)


def fill(field, text):
    """Replaces what's in the nth text field."""
    boxes = [x for x in nodes() if 'EditText' in x[4]]
    if len(boxes) <= field:
        return fail(f'no text field {field}')
    for attempt in range(3):
        touch(boxes[field][2], boxes[field][3])
        sh('input keyevent KEYCODE_MOVE_END')
        sh('input keyevent ' + ' '.join(['67'] * 24))
        sh('input text "' + text.replace(' ', '%s') + '"')
        time.sleep(0.6)
        # A busy emulator sometimes drops the last letters
        now = [x[0] for x in nodes() if 'EditText' in x[4]]
        if len(now) > field and not now[field] and text and attempt == 0:
            # The first letters can go missing while the keyboard is still opening. A hidden key also looks empty, and typing it again does no harm.
            continue
        if len(now) <= field or now[field] == text or (now[field] and not text.startswith(now[field])) or not (now[field] or text.isdigit()):
            break


def field(label):
    """Which text field this label belongs to: it's on the field, it's what the field is called, or it stands right above it."""
    seen = nodes()
    fields = [x for x in seen if 'EditText' in x[4]]
    for i, x in enumerate(fields):
        if x[1] == label:
            return i
    for spot in [x for x in seen if x[0] == label and 'EditText' not in x[4]]:
        for i, x in enumerate(fields):
            l, t, r, b = x[5]
            if l <= spot[2] <= r and t - 40 <= spot[3] <= b + 40:
                return i
        below = [(x[5][1], i) for i, x in enumerate(fields) if x[5][0] - 20 <= spot[5][0] <= x[5][2] and 0 <= x[5][1] - spot[5][3] < 60]
        if below:
            return min(below)[1]
    return None


def part(tab, name=None):
    """Goes from the dashboard to a part of a tab, the way somebody would in the signature look, which has no bar at the bottom."""
    fresh()
    if tab == 'Workouts':
        open_log()
    elif tab == 'Food':
        card('Nutrition')
        tap('Open Food Diary')
    else:
        tap({'Progress': 'Trends & Body Composition', 'Health': 'Recovery, Sleep & Vitals'}[tab])
    time.sleep(1.2)
    if name:
        up()
        open_tab(name)
        time.sleep(1.5)


def turned(sideways):
    """Turns the phone."""
    sh('settings put system accelerometer_rotation 0; settings put system user_rotation ' + ('1' if sideways else '0'))
    time.sleep(3)


def hide_keyboard():
    """Back closes the keyboard, but without one it would leave the screen."""
    if 'mInputShown=true' in sh('dumpsys input_method | grep mInputShown'):
        back()


def fill_in(label, text, keyboard=False):
    """Fills the field with this label, wherever the screen has scrolled to. Closes the keyboard after, unless asked not to."""
    for swipe in ('', '540 1300 540 900 300', '540 1300 540 900 300', '540 700 540 1500 300', '540 700 540 1500 300'):
        if swipe:
            sh(f'input swipe {swipe}')
            time.sleep(0.8)
        n = field(label)
        if n is not None:
            fill(n, text)
            if not keyboard:
                hide_keyboard()
            return
    fail(f'no field called "{label}"')


def fill_in_below(label, text):
    """Scrolls down until the field shows, then fills it."""
    shows(label)
    fill_in(label, text)


def fill_setting(label, text):
    """Fills a number in Settings, with the field clear of the bottom edge."""
    shows(label)
    sh('input swipe 540 1400 540 1100 300')
    time.sleep(0.8)
    fill_in(label, text)


def type_in(label, text):
    """For long text with quotes and brackets, such as JSON. It mustn't contain an apostrophe."""
    spot = find(label)
    if not spot:
        return fail(f'no field called "{label}"')
    touch(spot[2], spot[3])
    # In small pieces, because Android throws away keys that are still waiting ten seconds after the command began, and a slow emulator takes that long
    sh('; '.join("input text '" + text[i:i + 16].replace(' ', '%s') + "'" for i in range(0, len(text), 16)))
    time.sleep(3)
    hide_keyboard()


def open_log():
    """The Strength card starts open, so its button may already be there."""
    if not find('Open Workout Log'):
        up()
        if not shows('Open Workout Log'):
            card('Strength')
    tap('Open Workout Log')


def card(name):
    """Goes to a card with its tile at the top of the dashboard. A tap on the card itself would fold it in the signature look."""
    up()
    tap(name, scroll=False)
    time.sleep(1)


def back():
    sh('input keyevent 4')
    time.sleep(0.9)


def up():
    for _ in range(4):
        # Slowly, because everything between down and up is left out when the app takes longer than this for the first touch, and that would be a tap
        sh('input swipe 540 760 540 1960 800')
    time.sleep(0.5)
    # A long page needs more of them. At the top, another one changes nothing.
    before = texts()[:8]
    for _ in range(6):
        sh('input swipe 540 760 540 1960 800')
        time.sleep(0.5)
        now = texts()[:8]
        if now == before:
            break
        before = now


def fresh():
    """Starts over at the top of the dashboard, whatever was open before."""
    sh(f'am force-stop {PKG}')
    launch()
    # The cards move a little while the log is still loading
    time.sleep(3)


# Which row of the main list has what
HUBS = {'Goals & Body': ('Calories & Macros', 'Target Weight', 'Body Profile & DEXA', 'Strength Level', 'Daily & Weekly Goals', 'Active Day'), 'Workouts': ('Workout Defaults', 'Main Lift or Done Tired', 'Exercise Muscles', 'Deleted Exercises'),
        'Food': ('Meals', 'Nutrient Goals', 'Allergies & Diet', 'Food Databases', 'Portion References'), 'Appearance': ('Dashboard Cards', 'Home Screen Widgets', 'Units'),
        'Notifications': ('Reminders', 'Quick Logging & Automation'), 'AI & Coach': ('AI Provider', 'Without an API Key'), 'Updates & Setup': ('Check for Updates', 'Install Update', 'Re-run Setup Guide', 'Check on Startup', 'Crash Log'), 'Credits & Support': ('Support on Ko-fi',),
        'Apps & Devices': ('Health Connect', 'Google Health', 'Renpho Health', 'RingConn')}


def settings_page(row):
    """Opens Settings from the dashboard, and then the page behind one of its rows, through the row it's under."""
    tap('Settings')
    hub = next((h for h, rows in HUBS.items() if row in rows), None)
    if hub:
        tap(hub)
        time.sleep(0.8)
    tap(row)
    time.sleep(0.8)


def ground():
    """How bright the page is behind its cards, from 0 to 255, taken in the narrow margin at its left edge."""
    img = Image.open(io.BytesIO(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)).convert('L')
    strip = sorted(img.getpixel((6, y)) for y in range(img.height // 5, img.height * 3 // 4, 20))
    return strip[len(strip) // 2]


def skip_setup():
    """A new install opens with the setup guide. Its first start can take a busy emulator a while."""
    for _ in range(15):
        if find('Skip Setup'):
            tap('Skip Setup', scroll=False)
            time.sleep(1.5)
            return
        if find('Settings'):
            return
        time.sleep(2)


def launch():
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(4)


def bars_top():
    """Where the navigation bar starts, in pixels."""
    size = [int(x) for x in re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1]]
    bars = re.findall(r'type=navigationBars[^\n]*?frame=\[\d+,(\d+)\]', sh('dumpsys window'))
    return min([int(b) for b in bars if int(b) > size[1] // 2] or [size[1]])


def alive(where):
    if not sh(f'pidof {PKG}').strip():
        fail('the app closed at: ' + where)
        launch()


def sql(query):
    return sh(f'sqlite3 {DB} "{query}"').strip()


def api():
    """Android's number for its version: 33 is Android 13, and 37 is Android 17."""
    return int(sh('getprop ro.build.version.sdk').strip() or 0)


def boot():
    adb('root')
    time.sleep(3)
    adb('wait-for-device')
    sh('settings put system screen_off_timeout 1800000')
    sh('settings put global hide_error_dialogs 1')
    sh('settings put global auto_time 0')
    sh('cmd alarm set-timezone America/Toronto')
    time.sleep(20)
