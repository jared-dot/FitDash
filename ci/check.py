"""Installs the built APK on an emulator, adds sample workouts and walks through the app."""
import datetime, glob, json, random, sys, time, traceback
from xml.etree import ElementTree
from phone import *
import check_food, check_phone, check_setup

BENCH = 'Flat Barbell Bench Press'
EXTRAS = ['EZ-Bar Preacher Curl', 'Lateral Raise', 'Cable Crossover', 'Hanging Leg Raise', 'Triceps Pushdown', 'Barbell Shrug', 'Calf Raise', 'Face Pull']


def seed():
    """Ten weeks of workouts, the last one six days ago."""
    random.seed(4)
    today = datetime.date.fromisoformat(sh('date +%F').strip())
    rows = []
    for week in range(10):
        day = today - datetime.timedelta(days=6 + week * 7)
        for position, (name, group, weight) in enumerate([(BENCH, 'Chest', 145 - week * 1.5), ('Lat Pulldown', 'Back', 130 - week), ('Hack Squat', 'Legs', 230 - week * 3)]):
            for _ in range(3):
                rows.append(f"('{day}','{name}','{group}',{round(weight / 2.5) * 2.5},{random.randint(6, 10)},'',{position},0,1)")
    # The last day is a long one, with more than fits on a screen
    day = today - datetime.timedelta(days=6)
    for position, name in enumerate(EXTRAS):
        rows += [f"('{day}','{name}','Arms',40,12,'',{position + 3},0,1)"] * 4
    open('seed.sql', 'w').write('INSERT INTO SetEntry(date,exercise,category,weight,reps,notes,position,superset,done) VALUES\n' + ',\n'.join(rows) + ';')
    adb('push', 'seed.sql', '/sdcard/seed.sql')
    sh(f'am force-stop {PKG}')
    sh(f'sqlite3 {DB} < /sdcard/seed.sql; chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    expect(sql('SELECT count(*) FROM SetEntry') == str(len(rows)), f'{len(rows)} sample sets added')


def dashboard():
    launch()
    alive('opening')
    shot('01_dashboard')
    expect(shows('AI Coach', False) and shows('Analyze', False), 'the coach is one line')
    expect(not find('Copy Prompt'), 'the coach starts collapsed')
    expect(shows('Workout Overdue', False), 'a missed workout is called out')
    tap('Expand coach')
    expect(shows('Copy Prompt', False), 'the coach opens')
    expect(find('Today') and find('Week') and not find('Food'), 'the coach on Home has the day and the week')
    shot('02_coach_open')
    tap('Collapse coach')
    up()
    row = [x for x in nodes() if x[0] in ('Strength', 'Steps', 'Sleep', 'Nutrition', 'Weight') and x[3] < 900]
    expect(len(row) >= 5 and max(x[3] for x in row[:5]) - min(x[3] for x in row[:5]) < 60, 'the mini-dashboard has its five tiles in a row')
    for i, (name, inside) in enumerate([('Steps', '7-day average'), ('Sleep', 'Bedtime window'), ('Nutrition', 'Protein window'), ('Weight', '4-week trend')]):
        up()
        tap(name, scroll=False)
        time.sleep(1)
        title = find(f'Collapse {name}')
        expect(title and title[3] < 1700 and find(inside), f'the {name} tile goes down to its card, which is open')
        body = find(inside)
        if body:
            touch(body[2], body[3])
            expect(find(inside), f'a tap inside the {name} card leaves it open')
        expect(not find('Walk window'), 'no walk window')
        expect(not find('Recent activities'), 'no activities until they are turned on')
        if name == 'Nutrition':
            expect(shows("Today's source") and shows('7-day average', False), 'Nutrition ends with the average and where the numbers are from')
            expect(not find('Open MyFitnessPal'), 'Nutrition has no button to another app')
            shows('Open Food Diary')
            source, button = find("Today's source"), find('Open Food Diary')
            expect(source and button and button[3] > source[3], 'its button is at the bottom, as on the other cards')
        shot(f'03_card_{i}_{name.lower()}')
        alive(name)
    folding()


def folding():
    """The signature look's cards fold up at the top part or the chevron, stay that way, and open again. Their buttons don't fold them."""
    fresh()
    tap('Strength', scroll=False)
    time.sleep(1)
    expect(find('Open Workout Log'), 'the Strength card is open')
    tap('Standards', scroll=False)
    time.sleep(0.8)
    expect(find('Close'), 'the level opens the standards')
    tap('Close', scroll=False)
    expect(find('Open Workout Log') and find('Collapse Strength'), 'without folding the card')
    title = find('Collapse Strength')
    # Next to the chevron, on the line with this week's workouts
    expect(find('% to ', False), 'the ring says how far the next level is')
    shot('03w_level', log=True)
    line = find('/4 workouts this week', False)
    touch(line[2], line[3])
    expect(title and find('Expand Strength') and not find('Open Workout Log'), 'a tap on the top part folds it')
    shot('03x_folded', log=True)
    for name in ('Steps', 'Sleep', 'Nutrition', 'Weight'):
        tap(f'Collapse {name}')
    up()
    shot('03x_all_folded', log=True)
    fresh()
    expect(shows('Expand Strength') and not find('Open Workout Log'), 'what is folded stays folded after a restart')
    up()
    tap('Nutrition', scroll=False)
    time.sleep(1.2)
    expect(find('Collapse Nutrition') and find('Protein window'), 'its tile opens a folded card and goes there')
    for name in ('Strength', 'Steps', 'Sleep', 'Weight'):
        up()
        tap(name, scroll=False)
        time.sleep(1.2)
        expect(find(f'Collapse {name}'), f'{name} opens as well')
    shot('03x_open', log=True)
    # All the way down
    tap('Trends & Body Composition')
    time.sleep(1.5)
    expect(find('7 days') and find('30 days'), 'the last card opens the whole Progress page')
    shot('03y_progress', log=True)
    back()
    expect(find('Settings'), 'and back leads home')
    shows('Trends & Body Composition')
    expect(not find('Training'), 'with none of its charts on the dashboard')
    shot('03z_end', log=True)
    alive('folding')


def strength():
    launch()
    up()
    tap('Standards')
    expect(shows('Based on 3 of 6 lifts', False), 'the level comes from the lifts that were logged')
    shot('03a_standards')
    sh('input swipe 540 1500 540 700 300')
    time.sleep(1)
    shot('03b_standards_more')
    up()
    tap('Exercise Mapping', scroll=False)
    shot('03c_mapping')
    tap('Lat Pulldown')
    shot('03d_mapping_choice')
    # One tap on a lift saves it
    tap('Not part of the level')
    expect(sql("SELECT lift,source FROM ExerciseMapping WHERE name='lat pulldown'") == 'OTHER|You', 'a changed mapping is saved')
    tap('Done', scroll=False)
    tap('Close', scroll=False)
    expect(shows('Based on 2 of 6 lifts', False), 'the level follows the mapping')
    tap('Close', scroll=False)
    alive('strength')


def profile():
    sh(f'am force-stop {PKG}')
    launch()
    settings_page('Body Profile & DEXA')
    for _ in range(6):
        if find('Feet') and find('Male'):
            break
        sh('input swipe 540 1600 540 1000 300')
        time.sleep(0.8)
    boxes = [x for x in nodes() if 'EditText' in x[4]]
    first = next(i for i, x in enumerate(boxes) if abs(x[3] - find('Feet')[3]) < 90)
    fill(first, '5')
    fill(first + 1, '10')
    back()
    tap('Male')
    tap('Cut')
    shot('09a_profile')
    expect(sql('SELECT height,sex,phase FROM BodyProfile') == '70.0|Male|Cut', 'the profile is saved')
    tap('Log DEXA scan')
    tap(sh('date +%Y').strip(), scroll=False)
    tap(str(int(sh('date +%Y')) - 1), scroll=False)
    fill(0, '29.6')
    fill(1, '180')
    time.sleep(1)
    shot('09b_dexa')
    tap('Save', scroll=False)
    tap('Log follow-up DEXA')
    fill(0, '24.1')
    fill(1, '172')
    time.sleep(1)
    # The keyboard is still open here, so this also checks that Save stays above it
    expect(shows('points body fat', False), 'a follow-up compares itself with the last scan')
    shot('09c_follow_up')
    tap('Save', scroll=False)
    expect(sql('SELECT count(*) FROM BodyScan') == '2', 'both scans are kept')
    shot('09d_anchor')
    alive('profile')


def history():
    sh('cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton')
    time.sleep(4)
    launch()
    up()
    card('Strength')
    tap('Open Workout Log')
    # The last workout is six days back
    for _ in range(6):
        tap('Previous day', scroll=False)
    # These sets are as an older version saved them, with a tag it gave by their order. That stays until you change or clear it.
    role = f"SELECT DISTINCT sessionRole,roleFrom FROM SetEntry WHERE exercise='{BENCH}' AND date=(SELECT max(date) FROM SetEntry)"
    expect(sql(role) == 'PRIMARY|AUTO', 'a tag from before is kept')
    expect(find('Primary: main lift'), 'and says in plain words what it means')
    tap('Options for ' + BENCH, exact=False, scroll=False)
    tap('Main lift or done tired?', scroll=False)
    expect(find('Primary: main lift, done fresh') and find('Counts toward your strength level.') and find('Secondary: done later, already tired') and find('No tag'), 'the choices explain themselves')
    shot('03d_tags', log=True)
    tap('Secondary: done later, already tired', scroll=False)
    time.sleep(1)
    expect(sql(role) == 'SECONDARY|YOU' and find('Secondary: done tired'), 'it can be made secondary')
    shot('03e_roles')
    tap('Options for ' + BENCH, exact=False, scroll=False)
    tap('Main lift or done tired?', scroll=False)
    tap('Primary: main lift, done fresh', scroll=False)
    time.sleep(1)
    expect(sql(role) == 'PRIMARY|YOU', 'and primary again')
    tap(BENCH, exact=False)
    tap('History', exact=False)
    shot('04_history')
    row = [x for x in nodes() if x[0] == 'reps'][0]
    touch(row[2], row[3])
    expect(all(shows(x, False) for x in ('Estimated 1RM', 'Total Volume', 'Edit Set', 'Copy Set')), 'tapping a set opens its details')
    shot('05_set_details')
    tap('Edit Set')
    fill(0, '150')
    fill(1, '5')
    shot('06_edit_set')
    tap('Save', scroll=False)
    expect(sql(f"SELECT count(*) FROM SetEntry WHERE exercise='{BENCH}' AND weight=150 AND reps=5 AND done=1") == '1', 'an edited set is saved')
    row = [x for x in nodes() if x[0] == 'reps'][0]
    touch(row[2], row[3])
    tap('Copy Set')
    expect(sql(f"SELECT weight,reps,done FROM SetEntry WHERE date='{sh('date +%F').strip()}'") == '150.0|5|0', 'a copied set lands in today, not ticked yet')
    tap('Graph', exact=False)
    graph = find('Graph:', exact=False)
    shot('07_graph')
    expect(shows('Tap a point on the graph', False), 'no point is selected at first')
    if graph:
        l, t, r, b = graph[5]
        # The newest point, which is the long day
        touch(r - 45, (t + b) // 2)
        expect(not shows('exercises,', False) and shows(' reps)', False), 'tapping a point only selects it')
        shot('07b_point_selected')
        tap(' reps)', exact=False, scroll=False)
        expect(shows('11 exercises, 41 sets', False) and shows('Viewing', False), 'tapping the strip opens that day and marks the exercise')
        shot('08_graph_day')
        close = find('Close')
        expect(close and close[5][3] < bars_top(), f'Close sits above the navigation bar, {close and close[5]} against {bars_top()}')
        for _ in range(8):
            sh('input swipe 540 1500 540 700 200')
        time.sleep(0.8)
        expect(shows('Face Pull', False), 'a long day scrolls to its last exercise')
        same = find('Close')
        expect(same and same[5] == close[5], 'Close stays in place while the day scrolls')
        shot('08b_graph_day_end')
        tap('Close', scroll=False)
        expect(not find('Viewing'), 'Close closes it')
    else:
        fail('no graph')
    alive('history')
    sh('cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural')
    time.sleep(3)


def settings():
    sh(f'am force-stop {PKG}')
    launch()
    tap('Settings')
    expect(all(find(x) for x in ('Goals & Body', 'Workouts', 'Food', 'Sleep & Bedtime', 'AI & Coach', 'Apps & Devices', 'Backup & Sync')), 'Settings is a short list')
    shot('07_settings', log=True)
    for hub, inside in (('Workouts', 'Exercise Muscles'), ('Food', 'Food Databases'), ('Appearance', 'Dashboard Cards'), ('Notifications', 'Reminders'), ('AI & Coach', 'AI Provider'), ('Updates & Setup', 'Check on Startup'), ('Credits & Support', 'Support on Ko-fi')):
        tap(hub)
        expect(shows(inside), f'{hub} has a page of its own')
        shot('07_settings_' + hub.split()[0].lower(), log=hub in ('Workouts', 'Appearance'))
        back()
        up()
    tap('Goals & Body')
    expect(shows('7:00 am to 10:00 pm') and shows('Smart Pace Warnings'), 'a page shows what is set')
    tap('Active Day')
    expect(shows('Active day starts'), 'the active day can be set')
    shot('08_pace_settings')
    back()
    expect(shows('Smart Pace Warnings'), 'back leads to the page it is on')
    back()
    tap('Sleep & Bedtime')
    tap('Target bedtime')
    shot('09_time_picker')
    tap('Save', scroll=False)
    expect(shows('11:00 pm', False), 'the bedtime is saved')
    tap('Bedtime reminder')
    time.sleep(1)
    if find('Allow'):
        shot('10_notification_permission')
        tap('Allow', scroll=False)
    shot('11_bedtime_settings')
    expect('BEDTIME' in sh(f'dumpsys alarm | grep {PKG}.BEDTIME'), 'the reminder is scheduled')
    tap('See It')
    time.sleep(2)
    expect(find('Remind Me in 10 Minutes') and find("I'm Winding Down") and find('Lights out at', False), 'the bedtime screen is calm and can be put off')
    shot('11b_wind_down', log=True)
    tap("I'm Winding Down", scroll=False)
    time.sleep(1)
    expect(shows('Wind-Down Screen') and not find('Remind Me in 10 Minutes'), 'and one tap closes it')
    back()
    tap('Workouts')
    tap('Show Cardio Tracking')
    shot('12_cardio_on')
    back()
    back()
    up()
    card('Steps')
    expect(shows('Recent activities'), 'activities show once turned on')
    shot('13_activities')
    card('Steps')
    tap('Collapse Steps', scroll=False)
    expect(find('Expand Steps') and not find('Recent activities') and find('Sleep'), 'and are put away with their card')
    tap('Expand Steps', scroll=False)
    expect(shows('Recent activities'), 'and come back with it')
    alive('settings')


def apps():
    """The list of connections, and signing in to Google Health with a client ID of your own."""
    fresh()
    tap('Settings')
    tap('Apps & Devices')
    expect(find('Health Connect') and find('Google Health') and shows('Renpho Health'), 'Apps & Devices lists the three connections')
    shot('14_apps', log=True)
    expect(shows('Strava') and shows('Samsung Health'), 'and what to do about other apps')
    up()
    tap('Connected', scroll=False)
    expect(not find('Google Health') and not find('Strava'), 'Connected only has what is connected')
    tap('All', scroll=False)
    tap('Renpho Health')
    expect(shows('Open Renpho Health'), 'Renpho goes through Health Connect')
    back()
    tap('Google Health')
    shot('14_google', log=True)
    expect(shows('com.example.fitdash') and shows('SHA-1'), 'Google Health shows what its setup needs')
    # An answer to a sign-in nobody started
    sh(f"am start -a android.intent.action.VIEW -d '{PKG}:/oauth2redirect?code=x&state=y' {PKG}")
    time.sleep(2)
    # The state is at the top, and the setup below it can be longer than the screen
    up()
    expect(find('Google Health') and shows('Not connected'), 'a sign-in nobody started is ignored')
    back()
    back()
    up()
    tap('Appearance')
    tap('Liquid Glass')
    back()
    up()
    tap('Apps & Devices')
    time.sleep(1)
    shot('14_apps_glass', log=True)
    back()
    up()
    tap('Appearance')
    tap('GTA 6')
    back()
    back()
    up()
    alive('Apps & Devices')


def opened(host):
    """Whether the last thing Android was asked to open is a page there. It notes that with the address, but only as far as the host."""
    asked = [x for x in sh("logcat -d -s ActivityTaskManager:I").splitlines() if 'START u0' in x][-3:]
    print('OPENED', asked)
    shot('07c_' + host.split('.')[0], log=True)
    return any('android.intent.action.VIEW' in x and host in x for x in asked)


def credits():
    """Who made it, and a link that opens."""
    fresh()
    tap('Settings')
    tap('Credits & Support')
    expect(shows('Built by Jared Alasa-as'), 'Settings says who built it')
    expect(shows('Support on Ko-fi'), 'and how to support it')
    shot('07b_credits', log=True)
    tap('Support on Ko-fi')
    time.sleep(3)
    expect(opened('ko-fi.com'), 'the link opens in the browser')
    alive('credits')


def remember_setting(**changes):
    """Writes the app's settings while it's closed. None takes one out, a number is a long, and anything else a text."""
    path = f'{DATA}/shared_prefs/settings.xml'
    sh(f'am force-stop {PKG}')
    time.sleep(1)
    text = sh(f'cat {path} 2>/dev/null')
    # The first release only has the file once something was changed
    tree = ElementTree.fromstring(text or '<map></map>')
    for name, value in changes.items():
        for old in [x for x in tree if x.get('name') == name]:
            tree.remove(old)
        if isinstance(value, int):
            ElementTree.SubElement(tree, 'long', name=name, value=str(value))
        elif value is not None:
            ElementTree.SubElement(tree, 'string', name=name).text = value
    with open('settings.xml', 'w', encoding='utf-8') as f:
        f.write(ElementTree.tostring(tree, encoding='unicode'))
    adb('push', 'settings.xml', '/data/local/tmp/settings.xml')
    if not text:
        sh(f'mkdir -p {DATA}/shared_prefs; touch {path}; chown -R $(stat -c %u:%g {DATA}) {DATA}/shared_prefs; chmod 771 {DATA}/shared_prefs; chmod 660 {path}; restorecon -R {DATA}/shared_prefs')
    sh(f'cat /data/local/tmp/settings.xml > {path}')


def setting(name):
    return next((x.get('value') or x.text for x in ElementTree.fromstring(sh(f'cat {DATA}/shared_prefs/settings.xml')) if x.get('name') == name), None)


def update():
    """A newer version introduces itself when the app opens, can wait, and trouble with the connection stays out of sight."""
    now = lambda: int(sh('date +%s').strip()) * 1000
    page = 'https://github.com/jared-dot/FitDash/releases/tag/v99.0.0'
    found = json.dumps({'tag_name': 'v99.0.0', 'name': 'FitDash 99.0.0', 'body': '**New**\n' + '\n'.join(f'- Something new, number {i}' for i in range(1, 15)), 'html_url': page,
                        'assets': [{'name': 'FitDash-99.0.0.apk', 'browser_download_url': page.replace('tag', 'download') + '/FitDash-99.0.0.apk', 'size': 62000000}]})
    # As an earlier check would have left it, so nothing depends on what's released today
    remember_setting(update_found=found, update_checked_at=now())
    launch()
    expect(find('Update Available') and find('FitDash 99.0.0 is out', False), 'a newer version is announced on opening')
    expect(find('Update') and find('View Release') and find('Later'), 'with a way to get it, to read about it, and to wait')
    shot('90_update', log=True)
    tap('View Release', scroll=False)
    time.sleep(3)
    expect(opened('github.com'), 'View Release opens GitHub')
    launch()
    tap('Later', scroll=False)
    time.sleep(1)
    expect(not find('Update Available') and find('Settings'), 'Later puts it away')
    fresh()
    expect(not find('Update Available') and not find('FitDash 99.0.0 is out', False), 'and it stays away the next time')
    tap('Settings')
    expect(shows('Update ready'), 'Settings says so')
    tap('Updates & Setup')
    expect(shows('Install Update'), 'and still has it')
    remember_setting(update_later_at=now() - 25 * 3600 * 1000, update_checked_at=now())
    launch()
    expect(find('Update Available'), 'a day later it asks again')
    back()
    time.sleep(1)
    expect(not find('Update Available') and setting('update_later') == 'v99.0.0', 'going back means later too')

    # Without a connection
    sh('svc wifi disable; svc data disable')
    time.sleep(4)
    remember_setting(update_found=None, update_later=None, update_checked_at=0)
    launch()
    time.sleep(6)
    expect(find('Settings') and not find('GitHub', False), 'no connection is no news')
    left = now() - int(setting('update_checked_at') or 0)
    expect(45 * 60000 < left < 55 * 60000, f'and it tries again soon: {left // 60000} minutes')
    sh('svc wifi enable; svc data enable')
    time.sleep(12)
    # The real thing: coming back to the app is enough, without starting it anew
    sh('input keyevent 3')
    sh(f'am force-stop {PKG}')
    remember_setting(update_checked_at=0)
    launch()
    time.sleep(8)
    print('CHECKED', now() - int(setting('update_checked_at') or 0), 'ms ago, found', setting('update_found'))
    expect(find('Settings'), 'the check never holds up the dashboard')
    alive('the update prompt')


def tour(looks, log=False):
    """The main screens in each of these looks. With `log` the pictures are in the job's log as well."""
    fresh()
    for label, mode in looks:
        name = label.split()[0].lower() + '_' + mode.lower()
        tap('Settings')
        up()
        tap('Appearance')
        tap(label)
        tap(mode)
        time.sleep(1)
        shot(f'50_{name}_settings', log=log)
        back()
        back()
        time.sleep(1)
        up()
        shot(f'51_{name}_home', log=log)
        expect(shows('Workout window') and shows('Protein window') and shows('4-week trend'), f'{label}, {mode}: every card is open')
        up()
        shows('Collapse Strength')
        tap('Collapse Strength', scroll=False)
        expect(find('Expand Strength') and not find('Open Workout Log'), 'cards fold in every look')
        tap('Expand Strength', scroll=False)
        expect(find('Collapse Strength'), 'and open again')
        shows('4-week trend')
        expect(shows('Log Weight') or shows('Open Weight & Body'), 'with its buttons')
        expect(not find('Trends & Body Composition') and not find('Recovery, Sleep & Vitals'), 'without the rows that stand in for the bar')
        shot(f'52_{name}_home_end', log=log)
        for tab, title in (('Food', 'Diary'), ('Workouts', 'Log'), ('Progress', '7 days'), ('Health', 'Recovery')):
            tap_last(tab)
            time.sleep(1)
            expect(lit(title), f'{label}, {mode}: {tab} opens')
            # The emulator itself is light, so a page that asked Android instead of the app would show here
            light = ground()
            expect(light > 200 if mode == 'Light' else light < 60, f'{label}, {mode}: {tab} has the right ground: {light}')
            shot(f'53_{name}_{tab.lower()}', log=log)
        tap('Home', scroll=False)
        up()
        alive(name)


def glass():
    """On its own, because an emulator draws glass without a graphics chip and takes its time."""
    small()
    tour((('Liquid Glass', 'Light'),), log=True)
    glass_in_light()
    sheets('light')
    tour((('Liquid Glass', 'Dark'),))
    sheets('dark')
    fresh()
    drag()


def sheets(mode):
    """What an iPhone has: large titles that make room, sheets with Cancel and Save at the top, wheels, menus with a tick, and an alert."""
    fresh()
    tap('Settings')
    time.sleep(1)
    up()
    shot(f'54j_{mode}_settings', log=True)
    sh('input swipe 540 1500 540 700 500')
    time.sleep(1)
    shot(f'54k_{mode}_settings_scrolled', log=True)
    back()
    tap_last('Food')
    time.sleep(1)
    tap('Today', scroll=False)
    time.sleep(0.8)
    shot(f'54l_{mode}_calendar', log=True)
    back()
    tap_last('Progress')
    time.sleep(1)
    tap('Log Weight')
    time.sleep(1.2)
    shot(f'54m_{mode}_sheet', log=True)
    cancel, save, title = find('Cancel'), find('Save'), find('Log Weight')
    expect(cancel and save and title and cancel[2] < title[2] < save[2] and abs(cancel[3] - save[3]) < 30, 'Cancel is at the start of the sheet and Save at its end')
    sh(f'input swipe 540 {title[3]} 540 {title[3] + 700} 420')
    time.sleep(2)
    if find('Cancel'):
        shot(f'54m_{mode}_sheet_still_there', log=True)
        fail('a sheet can be pulled down to close it')
    else:
        print('ok: a sheet can be pulled down to close it')
    fresh()
    settings_page('Sleep & Bedtime')
    tap('Target bedtime' if find('Target bedtime') else 'Bedtime', scroll=False)
    time.sleep(1.2)
    shot(f'54n_{mode}_wheels', log=True)
    back()
    time.sleep(0.5)
    fresh()
    settings_page('Alarms')
    tap('Add an alarm', scroll=False)
    time.sleep(1.2)
    shot(f'54q_{mode}_alarm', log=True)
    tap('Save', scroll=False)
    time.sleep(1.5)
    # Android's own question, which would still be there after the app was closed
    if find('Don’t allow'):
        tap('Don’t allow', scroll=False)
        time.sleep(1)
    shot(f'54r_{mode}_alarms', log=True)
    fresh()
    card('Sleep')
    expect(shows('Deep • ') and find('REM • ', False) and find('Light • ', False) and find('Total awake • ', False), 'the night is a timeline with a row for each stage')
    shot(f'54s_{mode}_night', log=True)
    fresh()
    open_log()
    tap('More options', scroll=False)
    time.sleep(1)
    shot(f'54o_{mode}_menu', log=True)
    back()
    time.sleep(0.5)
    alive('sheets on glass')


def material():
    """Android's own style, in the wallpaper's colors: dialogs in the middle, sheets at the bottom and a pill on the bar."""
    tour((('Material You', 'Light'), ('Material You', 'Dark')), log=True)
    tap('Settings')
    time.sleep(1)
    up()
    shot('57a_you_settings', log=True)
    back()
    tap_last('Progress')
    time.sleep(1)
    tap('Log Weight')
    time.sleep(1.2)
    shot('57b_you_dialog', log=True)
    expect(find('Cancel') and find('Save'), 'a dialog has its answers')
    tap('Cancel', scroll=False)
    open_tab('Body')
    time.sleep(1)
    shot('57c_you_body', log=True)
    tap_last('Workouts')
    time.sleep(1)
    tap('Add exercise', scroll=False)
    time.sleep(1.5)
    shot('57d_you_exercises', log=True)
    tap('Options for ', exact=False, scroll=False)
    time.sleep(1.2)
    shot('57e_you_sheet', log=True)
    back()
    time.sleep(0.5)
    back()
    # Another wallpaper isn't needed to see the colors change
    tap('Settings') if find('Settings') else (tap_last('Home'), up(), tap('Settings'))
    up()
    tap('Appearance')
    tap('Forest colors')
    time.sleep(1.5)
    shot('57f_you_forest', log=True)
    tap('Wallpaper colors')
    time.sleep(1)
    alive('Material You')


def glass_in_light():
    """The body over the exercise list, and the alarm under the bedtime, where a light page shows what's washed out."""
    open_log()
    tap('Add exercise', scroll=False)
    time.sleep(1.5)
    shot('54e_light_browser', log=True)
    tap('Exercises for Lats', scroll=False)
    time.sleep(1.5)
    sh('input swipe 540 1700 540 1100 400')
    time.sleep(1)
    expect(find('Exercises for Chest') and find('Lats') and chip('Back: Lats'), 'the body stays in sight on glass while the list scrolls')
    shot('54f_light_lats', log=True)
    tap('By Muscle', scroll=False)
    time.sleep(1)
    shot('54g_light_large', log=True)
    fresh()
    settings_page('Sleep & Bedtime')
    shot('54h_light_alarm', log=True)
    expect(shows('Alarms'), 'the last line of a page can be reached')
    shot('54i_light_alarm_end', log=True)
    alive('glass in light')


def drag():
    """The lens on the bar follows a finger and snaps to the nearest tab."""
    tab = {x[0]: x for x in nodes() if x[0] in ('Home', 'Food', 'Workouts', 'Progress', 'Health') and x[3] > 1900}
    if len(tab) < 5:
        return fail(f'only {list(tab)} on the bar')
    y = tab['Home'][3]
    # A third of the way past Workouts is still nearest to Workouts
    x = tab['Workouts'][2] + (tab['Progress'][2] - tab['Workouts'][2]) // 3
    sh(f'input motionevent DOWN {tab["Home"][2]} {y}')
    for i in range(1, 9):
        sh(f'input motionevent MOVE {tab["Home"][2] + (x - tab["Home"][2]) * i // 8} {y}')
    shot('54c_lens_held')
    expect(not find('Programs'), 'nothing opens while it is held')
    sh(f'input motionevent UP {x} {y}')
    time.sleep(2)
    expect(lit('Log'), 'letting go opens the nearest tab')
    shot('54d_lens_landed')
    sh(f'input swipe {tab["Workouts"][2]} {y} {tab["Food"][2]} {y} 700')
    time.sleep(2)
    expect(lit('Diary'), 'and so does a quick drag')
    tap('Home', scroll=False)
    time.sleep(1)
    expect(find('Fitness') or find('Strength'), 'a plain tap still works')
    alive('dragging the lens')


def dexa_data():
    """The DEXA test builds save scans in pounds, as version 10 of the database. 1.0.0 failed to sync and closed when it was installed over one of them."""
    launch()
    sets = sql('SELECT count(*) FROM SetEntry')
    sh(f'am force-stop {PKG}')
    sql("DROP TABLE BodyScan; CREATE TABLE BodyScan (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, date TEXT NOT NULL, totalWeightLbs REAL, leanSoftTissueLbs REAL, fatLbs REAL, boneLbs REAL, notes TEXT NOT NULL, oldFatPercent REAL); "
        "INSERT INTO BodyScan VALUES (3,'2026-10-10',152.6,105.4,42.4,4.9,'Rexall',NULL); PRAGMA user_version=10;")
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    expect(sql('PRAGMA user_version') == '10', 'the data is as a DEXA build leaves it')
    launch()
    time.sleep(3)
    alive('opening data from a DEXA build')
    expect(find('Settings') and not find('Your data is from a newer FitDash'), 'it opens')
    shot('60_dexa_data')
    expect(sql('PRAGMA user_version') == '14' and sql('SELECT count(*) FROM SetEntry') == sets, 'with every set')
    expect(sql('SELECT date,weight,round(fat,1),lean FROM BodyScan') == '2026-10-10|152.6|27.8|105.4' and sql('SELECT boneLbs FROM BodyScanInPounds') == '4.9', 'and the scan, with its bone kept for the next DEXA build')
    # Something from the future is left alone
    sh(f'am force-stop {PKG}')
    sql('PRAGMA user_version=15')
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    launch()
    expect(find('Your data is from a newer FitDash'), 'data from a later version is explained')
    shot('61_newer_data')
    alive('data from a later version')
    sh(f'am force-stop {PKG}')
    sql('PRAGMA user_version=14')
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    launch()
    expect(find('Settings'), 'and is still there for the version it belongs to')


def looks():
    """The other templates, light and dark, and back to the first one."""
    tour((('Swiss Editorial', 'Light'), ('Swiss Editorial', 'Dark'), ('Warm Paper', 'Light'), ('Warm Paper', 'Dark')))
    # Tapping a tab again goes one step further
    tap_last('Food')
    time.sleep(0.8)
    tap_last('Food')
    expect(shows('Search for a food', False), 'Food again adds a food')
    back()
    tap_last('Workouts')
    time.sleep(0.8)
    tap_last('Workouts')
    expect(shows('Search exercises', False), 'Workouts again starts a workout')
    back()
    tap_last('Progress')
    tap('Log Weight')
    fill(0, '171.2')
    tap('Save', scroll=False)
    time.sleep(1)
    expect(sql("SELECT count(*) FROM BodyEntry WHERE weight=171.2") == '1' and shows('171.2 lbs'), 'a weigh-in can be logged from Progress')
    tap('Body Details')
    expect(find('Log Weight') and find('Lean mass'), 'the body is a part of Progress')
    shot('55_body', log=True)
    # The lit tab goes back to its first part
    tap_last('Progress')
    time.sleep(1)
    expect(find('30 days'), 'and Progress again leads to its overview')
    tap_last('Health')
    time.sleep(1)
    shot('55_health', log=True)
    open_tab('Wellness')
    time.sleep(1)
    expect(find('How Are You Today?'), 'Health has its parts')
    tap_last('Progress')
    tap_last('Health')
    time.sleep(1)
    expect(find('How Are You Today?'), 'and a tab stays on the part you left')
    tap('Home', scroll=False)
    tap('Settings')
    up()
    tap('Appearance')
    tap('GTA 6')
    expect(shows('Faithful dark palette'), 'the signature look says that it is locked')
    shot('56_signature')
    back()
    back()
    expect(not [x for x in nodes() if x[0] == 'Workouts' and x[3] > 1900] and shows('Open Workout Log'), 'and has its buttons on the cards instead of a bar')


LIFTS = ('Barbell Squat', 'Deadlift', 'Leg Press', 'Hack Squat', 'Barbell Row', 'Lat Pulldown', 'Pull Up', 'Overhead Press', 'Lateral Raise', 'Barbell Curl', 'Hammer Curl', 'Seated Leg Curl', 'Leg Extension Machine', 'Cable Crunch', 'Standing Calf Raise Machine', 'Flat Barbell Bench Press')


def long_day():
    """Today gets a workout that's longer than the screen, with one set left to do."""
    sh(f'am force-stop {PKG}')
    rows = [f"('{check_food.today()}','{name}','Legs',{100 + 5 * i},8,'',{i + 1},0,{0 if i == 1 and k == 1 else 1})" for i, name in enumerate(LIFTS) for k in range(2)]
    open('day.sql', 'w').write(f"DELETE FROM SetEntry WHERE date='{check_food.today()}'; INSERT INTO SetEntry(date,exercise,category,weight,reps,notes,position,superset,done) VALUES " + ','.join(rows) + ';')
    adb('push', 'day.sql', '/sdcard/day.sql')
    sh(f'sqlite3 {DB} < /sdcard/day.sql; chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    launch()
    time.sleep(3)
    if [x for x in nodes() if x[0] == 'Workouts' and x[3] > 1900]:
        tap_last('Workouts')
    else:
        open_log()
    time.sleep(1.5)


def saved_order():
    return sql(f"SELECT exercise FROM SetEntry WHERE date='{check_food.today()}' GROUP BY exercise ORDER BY min(position)").splitlines()


def hold(name):
    row = find(name)
    sh(f'input swipe {row[2]} {row[3]} {row[2]} {row[3]} 1100')
    time.sleep(1.2)


def exercises():
    """Selecting with a long press, dragging from the bottom to the top, replacing one, and the marks for what's done."""
    long_day()
    expect(shows('15 / 16 exercises done'), 'the day starts with how many exercises are done')
    expect(find('Exercise complete') and find('1 of 2 sets done'), 'a finished exercise has a mark, and an open one a ring')
    expect(not find('Drag to move', False), 'nothing to drag in the normal view')
    shot('60a_log')
    hold(LIFTS[0])
    expect(find('1 selected'), 'a long press selects')
    expect(len([x for x in nodes() if x[1].startswith('Drag to move')]) >= 11, 'one line each, so that many more fit')
    expect(not find('Exercise complete'), 'without the marks')
    shot('60b_selected')
    tap(LIFTS[2], scroll=False)
    expect(find('2 selected'), 'a tap adds another one')
    tap('Selection options', scroll=False)
    expect(find('Select All') and not find('Replace Exercise'), 'only a single exercise can be replaced')
    tap('Select All', scroll=False)
    expect(find('16 selected'), 'all of them can be selected')
    shot('60c_all')
    # From the bottom to the top. The finger rests near the edge, and the list has to do the rest.
    for _ in range(3):
        sh('input swipe 540 1900 540 900 500')
    time.sleep(1)
    last = find('Drag to move ' + LIFTS[-1])
    sh(f'input motionevent DOWN {last[2]} {last[3]}')
    for y in range(last[3] - 60, 330, -90):
        sh(f'input motionevent MOVE {last[2]} {y}')
    time.sleep(1)
    shot('60d_dragging')
    time.sleep(6)
    shot('60e_at_the_top')
    sh(f'input motionevent UP {last[2]} 330')
    time.sleep(1.5)
    want = [LIFTS[-1], *LIFTS[:-1]]
    expect(saved_order() == want, f'one drag takes the last exercise to the top: {saved_order()}')
    shot('60f_dropped')
    back()
    expect(not find('Drag to move', False) and lit('Log'), 'back leaves the selection')
    fresh()
    open_log()
    expect(saved_order() == want and find(LIFTS[-1]), 'the order is the same after a restart')
    # Replace the one with the open set
    up()
    hold(LIFTS[0])
    tap('Selection options', scroll=False)
    tap('Replace Exercise', scroll=False)
    time.sleep(1)
    expect(find('Replace Exercise') and find(LIFTS[0]), 'the picker says what is being replaced')
    shot('60g_picker')
    fill(0, 'split')
    back()
    tap('Bulgarian Split Squat', scroll=False)
    expect(shows('Keep the 2 sets'), 'it asks what to do with the logged sets')
    shot('60h_keep')
    tap('Keep the 2 sets')
    time.sleep(1)
    expect(saved_order() == [LIFTS[-1], 'Bulgarian Split Squat', *LIFTS[1:-1]], f'the new one is in the same place: {saved_order()}')
    expect(sql(f"SELECT count(*) FROM SetEntry WHERE date='{check_food.today()}'") == '32', 'and no set was added or lost')
    sh(f'am force-stop {PKG}')
    sql(f"UPDATE SetEntry SET done=1 WHERE date='{check_food.today()}'")
    launch()
    open_log()
    expect(shows('Workout Complete'), 'with every set ticked off, the workout is complete')
    shot('60i_complete')
    alive('exercises')


def glass_log():
    """The same list on glass."""
    long_day()
    shot('54a_glass_log')
    hold(LIFTS[0])
    expect(find('1 selected'), 'selecting works on glass')
    shot('54b_glass_selected')
    tap('Delete selected', scroll=False)
    time.sleep(1)
    shot('54p_glass_alert', log=True)
    expect(find('Remove') and find('Cancel'), 'it asks before a workout loses an exercise')
    tap('Cancel', scroll=False)
    time.sleep(0.6)
    back()
    tap(LIFTS[0], scroll=False)
    time.sleep(1.5)
    expect(find('Track') and (find('Show more') or find('Personal records')), 'an exercise opens on glass')
    shot('54c_glass_exercise', log=True)
    if find('Show more'):
        tap('Show more', scroll=False)
        time.sleep(0.8)
    shot('54c_glass_more', log=True)
    back()


def glass_pages():
    """Every part of every tab on dark glass, for a look at all of them side by side."""
    today = check_food.today()
    day = datetime.date.fromisoformat(today)
    sh(f'am force-stop {PKG}')
    routine(str(day - datetime.timedelta(days=day.weekday())), day.weekday() + 1)
    sql(f"DELETE FROM SetEntry WHERE date='{today}' AND exercise NOT IN ('Lat Pulldown','Barbell Row','{BENCH}','Barbell Curl','Pull Up'); UPDATE SetEntry SET done=0 WHERE date='{today}' AND exercise IN ('Barbell Curl','Pull Up','{BENCH}')")
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    launch()
    time.sleep(3)
    shot('58_home', log=True)
    for tab, names in PARTS:
        tap_last(tab)
        time.sleep(1.5)
        for name in names:
            open_tab(name)
            time.sleep(2)
            expect(lit(name), f'{name} opens on glass')
            shot(f'58_{tab.lower()}_{name.lower()}', log=True)
            if name == 'Log':
                rest(True)
                shot('58_rest', log=True)
                rest(False)
            if name == 'Programs':
                tap('Upper Lower')
                time.sleep(1.5)
                shot('58_routine', log=True)
                back()
                time.sleep(1)
            if name == 'Analysis':
                tap('Previous week', scroll=False)
                time.sleep(1.5)
                tap('Chest, ', exact=False, scroll=False)
                time.sleep(1.5)
                shot('58_muscle', log=True)
    alive('the pages on glass')


def macros():
    """The arrows next to the macros go round three ways to show them, and the choice is kept."""
    fresh()
    card('Nutrition')
    expect(shows('Consumed / Goal'), 'macros start with what was eaten and the goal')
    shot('57_macros_goal')
    tap('Show Remaining')
    expect(shows(' g left', False), 'then what is left')
    shot('58_macros_left')
    tap('Show Percent Share')
    expect(shows('Carbs • '), 'then the shares')
    shot('59_macros_share')
    fresh()
    card('Nutrition')
    expect(shows('Percent Share'), 'and it stays that way after a restart')
    tap('Open Food Diary')
    expect(shows('Fat • '), 'also in the diary')
    shot('59b_macros_diary')
    tap('Show Consumed / Goal')


def widgets():
    launch()
    up()
    settings_page('Home Screen Widgets')
    tap('Add 4-in-1 Widget')
    shot('14_widget_settings')
    for name in ('4-in-1', 'Steps', 'Nutrition'):
        if name != '4-in-1':
            # The buttons for single widgets are a little further down
            sh('input swipe 540 1500 540 1100 400')
            time.sleep(1)
            tap_last(name)
        time.sleep(1.5)
        if name == '4-in-1':
            shot('15_add_widget')
        expect(tap('Add to home screen', scroll=False), f'the launcher offers to add {name}')
        time.sleep(1.5)
        launch()
    sh('input keyevent 3')
    time.sleep(2)
    # New widgets can land on the second page
    if not find('Strength, ', exact=False):
        sh('input swipe 900 1200 150 1200 200')
        time.sleep(1.5)
    shot('16_home_screen')
    expect(shows('Workout Due', False) or shows('workouts', False), 'the widget shows the numbers')
    sleep = find('Sleep, ', exact=False)
    if sleep:
        touch(sleep[2], sleep[3])
        time.sleep(3)
        expect(shows('Bedtime window', False), 'tapping Sleep on the widget opens the Sleep card')
        shot('17_opened_from_widget')
    else:
        fail('no Sleep on the widget')
    expect('WidgetWorker' in sh(f'dumpsys jobscheduler {PKG}') or f'{PKG}/' in sh(f'dumpsys jobscheduler | grep {PKG}/'), 'the half-hourly refresh is scheduled')
    alive('widgets')


def notes():
    """FitDash's notifications as (id, channel), as Android has them."""
    lines = [x for x in sh('dumpsys notification --noredact').splitlines() if 'NotificationRecord(' in x and PKG in x]
    return sorted({(re.search(r' id=(\d+)', x).group(1), re.search(r'channel=(\w+)', x).group(1)) for x in lines if ' id=' in x and 'channel=' in x})


RUNNING, DONE = ('10', 'workout_timer_channel'), ('11', 'workout_timer_done_channel')


def timer():
    """The rest timer in the notification shade: its buttons, its end, and with the screen off."""
    def service():
        return 'isForeground=true' in sh(f'dumpsys activity services {PKG}/.RestService')

    def ends():
        return int((re.search(r'rest_ends" value="(\d+)', sh(f'cat {DATA}/shared_prefs/settings.xml')) or [0, 0])[1])

    def receiver(action):
        """What a button in the notification sends. Only for getting to where the buttons can be read."""
        sh(f'am broadcast -n {PKG}/.RestReceiver -a com.example.fitdash.REST_{action}')
        time.sleep(2)

    def press(x):
        """A button in the notification. While the seconds tick, the screen can't be read as text, so these are the places from when it was paused."""
        sh(f'input tap {x} {row}')
        time.sleep(2)

    def length(seconds):
        """Sets how long the next rest is, and starts it from the dashboard."""
        sh(f'am force-stop {PKG}')
        sh(f"sed -i 's/name=\"rest_total\" value=\"[0-9]*\"/name=\"rest_total\" value=\"{seconds}\"/' {DATA}/shared_prefs/settings.xml")
        launch()
        time.sleep(3)
        tap('Rest')

    fresh()
    settings_page('Workout Defaults')
    expect(shows('Notifications are off'), 'the settings say that notifications are off')
    shot('60_notifications_off')
    fresh()
    tap('Rest')
    time.sleep(1.5)
    expect(find('Allow'), 'starting a timer asks for notifications')
    shot('61_ask')
    tap('Allow', scroll=False)
    time.sleep(2)
    # While the seconds tick, the screen can't be read as text on every version, so the picture has to do
    shot('61b_pill', log=True)
    expect(RUNNING in notes() and service(), f'the countdown is in the shade, and a foreground service keeps it going: {notes()}')
    sh('input keyevent 3')
    # Right after going home, the phone sometimes ignores it
    for _ in range(5):
        time.sleep(1)
        sh('cmd statusbar expand-notifications')
        time.sleep(2.5)
        if 'NotificationShade' in sh('dumpsys window | grep mCurrentFocus'):
            break
    shot('62_shade', log=True)
    receiver('PAUSE')
    spots = {x[0]: x for x in nodes() if x[0] in ('+30 s', 'Resume', 'Stop')}
    expect(len(spots) == 3, f'its three buttons are there: {list(spots)}')
    row, add, pause, stop = spots['Stop'][3], spots['+30 s'][2], spots['Resume'][2], spots['Stop'][2] - 20
    tall = max((x[5][3] - x[5][1] for x in nodes() if re.fullmatch(r'\d+:\d\d', x[0])), default=0)
    expect(tall > 120, f'the time left is large: {tall} pixels tall, next to {row}')
    shot('63_paused_big', log=True)
    if find('Collapse'):
        tap('Collapse', scroll=False)
        time.sleep(1)
        expect(any(re.fullmatch(r'\d+:\d\d', x[0]) for x in nodes()), 'closed, the time is still there')
        shot('63_closed', log=True)
        tap('Expand', scroll=False)
        time.sleep(1)
    press(pause)
    expect(RUNNING in notes() and service(), 'it goes on from there')
    press(pause)
    expect(RUNNING in notes() and not service(), f'it can be paused from there, which stays in the shade with nothing running: {notes()}')
    expect(find('Paused'), 'and says so')
    shot('63_paused')
    press(pause)
    expect(RUNNING in notes() and service(), 'and resumed')
    before = ends()
    press(add)
    expect(abs(ends() - before - 30_000) < 100, f'+30 s adds half a minute: {ends() - before}')
    press(stop)
    expect(notes() == [] and not service() and ends() == 0, f'Stop clears it all: {notes()}')
    sh('cmd statusbar collapse')
    # The end, with the app in the background and then with the screen off
    length(12)
    sh('input keyevent 3')
    time.sleep(1)
    expect(RUNNING in notes(), 'a short one starts')
    time.sleep(9)
    for _ in range(8):
        if DONE in notes():
            break
        time.sleep(1)
    shot('64_over')
    expect(notes() == [DONE] and not service(), f'at zero, only the end is announced and the service is gone: {notes()}')
    launch()
    expect(DONE not in notes(), 'opening the app clears that')
    length(12)
    sh('input keyevent 26')
    time.sleep(17)
    expect(DONE in notes(), f'it also ends with the screen off: {notes()}')
    sh('input keyevent 224; wm dismiss-keyguard')
    time.sleep(2)
    # Stopped a moment after it was started, again and again
    launch()
    for _ in range(4):
        sh(f'am broadcast -n {PKG}/.RestReceiver -a com.example.fitdash.REST_RESUME; am broadcast -n {PKG}/.RestReceiver -a com.example.fitdash.REST_STOP')
    time.sleep(6)
    expect(RUNNING not in notes() and not service(), f'quick starts and stops leave nothing behind: {notes()}')
    alive('the timer')


def reminder():
    """Moves the clock to just before the reminder is due and waits for it."""
    day = sh('date +%m%d').strip()
    year = sh('date +%Y').strip()
    sh(f'date {day}2229{year}.40')
    sh('input keyevent 3')
    time.sleep(45)
    shade = sh('dumpsys notification --noredact')
    expect('Bedtime in 30 min' in shade, 'the bedtime reminder arrives on time')
    sh('cmd statusbar expand-notifications')
    time.sleep(2)
    shot('18_reminder')
    sh('cmd statusbar collapse')
    expect('BEDTIME' in sh(f'dumpsys alarm | grep {PKG}.BEDTIME'), "tomorrow's reminder is scheduled")
    launch()
    up()
    shot('19_late_evening')



def count(where):
    return int(sql(f'SELECT count(*) FROM {where}') or 0)


def superset():
    """The FitNotes way: hold one, tap the link, tap the others, confirm."""
    long_day()
    links = lambda: sql(f"SELECT DISTINCT exercise FROM SetEntry WHERE date='{check_food.today()}' AND superset>0 ORDER BY position").splitlines()
    before = links()
    hold(LIFTS[0])
    tap('Add to superset', scroll=False)
    expect(find('Superset: 1') and find('Tap the others, then confirm'), 'it asks for the others')
    tap(LIFTS[2], scroll=False)
    shot('80_superset', log=True)
    tap('Confirm superset', scroll=False)
    time.sleep(1.5)
    expect(set(links()) == set(before) | {LIFTS[0], LIFTS[2]}, f'they are one superset: {links()}')
    expect(find('Superset A') and lit('Log'), 'with its badge')
    hold(LIFTS[0])
    tap(LIFTS[2], scroll=False)
    tap('Unlink superset', scroll=False)
    time.sleep(1.5)
    expect(links() == before, f'and it can be taken apart: {links()}')
    alive('supersets')


def home_day():
    """Home is numbers at a glance. What's logged now and then is behind the plus, and nothing is left of the list everything used to be in."""
    fresh()
    expect(find('AI Coach') and not find('How are you today?') and not find('Water') and not find('Workout Logged'), 'Home starts with the numbers')
    shot('81_home', log=True)
    tap('Quick actions', scroll=False)
    shot('81_quick', log=True)
    tap('Add 250 ml of Water', scroll=False)
    time.sleep(1)
    expect(count("Tracked WHERE kind='water' AND value=250") == 1, 'a glass is behind the plus')
    expect(not shows('All Trackers') and shows('Recovery, Sleep & Vitals'), 'there is no list of trackers')
    # A link asks first, and other apps need to be allowed
    sh(f"am start -a android.intent.action.VIEW -d 'fitdash://water/500' {PKG}")
    time.sleep(2)
    expect(find('Add 500 ml of water?'), 'a link asks first')
    tap('Cancel', scroll=False)
    sh(f"am broadcast -a com.example.fitdash.LOG -n {PKG}/.LogReceiver --es log fitdash://water/500")
    time.sleep(2)
    expect(count("Tracked WHERE kind='water'") == 1, 'and other apps are ignored until they are allowed')
    # What a summary is about is one tap away
    for name, button, inside in (('Sleep', 'Sleep Details', 'Last Night'), ('Nutrition', 'Nutrition Details', 'kcal')):
        fresh()
        card(name)
        tap(button)
        time.sleep(1.2)
        expect(shows(inside, False), f'{name} leads to its page')
        back()
        expect(find('Settings'), 'and back leads home')
    alive('the day')


def food_parts():
    """Everything about food is next to the diary."""
    # What was eaten before the update isn't needed anymore, and this wants an empty day
    sh(f'am force-stop {PKG}')
    sql('DELETE FROM FoodLogEntry')
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    part('Food')
    expect(find('Diary') and find('Nutrition') and find('Recipes') and not find('Plan'), 'the diary has its parts')
    expect(len([x for x in nodes() if re.search(r'day, (logged|today|nothing|still)', x[0] + x[1])]) == 7, 'and the week as seven circles')
    expect(find('0.25 / 2 L') and find('Caffeine') and find('Breakfast') and find('Lunch'), 'drinks are one line, and the first meals fit under it')
    shot('82_diary', log=True)
    tap('Add 500 ml of water', scroll=False)
    time.sleep(1)
    expect(find('0.75 / 2 L') and count("Tracked WHERE kind='water'") == 2, 'one tap adds a glass')
    tap('Add caffeine', scroll=False)
    tap('Coffee', scroll=False)
    tap('Add', scroll=False)
    time.sleep(1)
    expect(find('95 mg'), 'and two a coffee')
    tap('Caffeine', scroll=False)
    time.sleep(1)
    expect(shows('Still active, estimated'), 'caffeine opens from there')
    back()
    expect(lit('Diary'), 'and back leads to the diary')
    tap('Previous day', scroll=False)
    expect(find('Yesterday'), 'the bar steps through the days')
    tap('Go to today', scroll=False)
    expect(find('Today'), 'and leads back')
    part('Food', 'Nutrition')
    for name, inside in (('Calories', 'Nothing logged on this day'), ('Macros', 'Nothing logged on this day'), ('Nutrients', 'Vitamin C'), ('AI Analysis', 'AI Food Analysis')):
        tap(name, scroll=False)
        time.sleep(1)
        expect(lit(name) and shows(inside, True), f'Nutrition has {name}, also on an empty day')
        up()
        shot('82_nutrition_' + name.split()[0].lower(), log=True)
    part('Food', 'Recipes')
    expect(find('Recipes') and find('Meals') and find('Foods'), 'recipes, meals and your own foods are next to each other')
    shot('82_recipes', log=True)
    tap('Add to Recipes', scroll=False)
    expect(find('From a Screenshot or Photo') and find('Find on the Web') and find('Paste a Link'), 'a recipe can come from anywhere')
    tap('Find on the Web', scroll=False)
    time.sleep(1.5)
    expect(find('Any recipe on the web'), 'the browser starts with a search')
    shot('82_browser', log=True)
    back()
    tap('Shopping list', scroll=False)
    time.sleep(1)
    expect(find('Add something'), 'the shopping list belongs to the recipes')
    back()
    expect(lit('Recipes'), 'and leads back to them')
    alive('food')


def health_parts():
    part('Health')
    expect(find('Recovery') and find('Sleep') and find('Vitals') and find('Wellness'), 'Health has its parts')
    expect(shows('Training Load') and shows('without a made-up score', False), 'recovery puts the signs together')
    up()
    shot('83_recovery', log=True)
    open_tab('Sleep')
    time.sleep(1)
    expect(find('Last Night') and shows('Sleep stages from ', False) and shows('Balance & Rhythm'), 'sleep has its night and its details')
    up()
    shot('83_sleep', log=True)
    open_tab('Vitals')
    time.sleep(1)
    tap('Add Reading')
    for label, value in (('Systolic', '121'), ('Diastolic', '79'), ('Pulse', '61')):
        fill_in(label, value)
    tap('Save', scroll=False)
    time.sleep(1.2)
    expect(count("Tracked WHERE kind='pressure' AND value=121 AND second=79 AND third=61") == 1 and find('121/79') and shows('Typed in', False), 'a reading is saved and says that it was typed in')
    shot('83_vitals', log=True)
    up()
    open_tab('Wellness')
    time.sleep(1)
    expect(find('How Are You Today?') and shows('Fasting') and shows('Medication & Supplements'), 'wellness is one page')
    up()
    tap('Mood Good', scroll=False)
    time.sleep(1)
    expect(count("DailyMetric WHERE kind='mood' AND value=4") == 1, 'one tap says how the day is')
    shot('83_wellness', log=True)
    tap('Previous day', scroll=False)
    expect(find('How Was the Day?') and not shows('Fasting'), 'yesterday can be filled in too')
    up()
    tap('Go to today', scroll=False)
    tap('Start 16:8')
    time.sleep(1.5)
    expect(shows('End Fast'), 'a fast counts down')
    tap('Details')
    time.sleep(1.5)
    shot('83_fasting', log=True)
    tap('End Fast')
    time.sleep(1)
    expect(count('Fast WHERE end IS NOT NULL') == 1, 'and ends')
    part('Health', 'Wellness')
    for button, title in (('Mood History', 'Over Time'), ('Check-in Trends', 'Over Time'), ('Add the First One', 'Add Medication or Supplement')):
        tap(button)
        time.sleep(1)
        expect(shows(title), f'{button} opens')
        back()
        expect(find('Wellness'), 'and leads back')
    alive('health')


def workout_parts():
    """The analysis with ten weeks of workouts, programs next to routines, and what helps while logging."""
    part('Workouts', 'Analysis')
    tap('Previous week', scroll=False)
    time.sleep(3)
    shot('84_analysis', log=True)
    expect(find('Chest, ', False) and find('Quads, ', False) and not find('Lats, ', False), 'the front has its muscles, each with its sets')
    tap('Chest, ', exact=False, scroll=False)
    time.sleep(1)
    expect(find('All Muscles') and shows('What Trained It'), 'a tap on the chest picks it')
    up()
    shot('84a_chest', log=True)
    # The other half of the chest, by nothing but its place on the picture. It's the same muscle, so this lets go of it.
    at = find('Chest, ', False)
    touch(1080 - at[2], at[3])
    expect(not find('All Muscles'), 'the same muscle again lets go, on either half')
    touch(at[2], at[3])
    tap('Exercises & History')
    expect(find('Pectoralis major') and shows('Works it directly'), 'its exercises and history are one tap further')
    shot('84b_chest_history', log=True)
    tap('Close', scroll=False)
    up()
    tap('All Muscles', scroll=False)
    expect(not find('All Muscles'), 'and the chip lets go as well')
    tap('Show the back', scroll=False)
    time.sleep(1.2)
    expect(find('Lats, ', False) and not find('Chest, ', False), 'the back has its own')
    tap('Glutes, ', exact=False, scroll=False)
    time.sleep(1)
    shot('84c_back', log=True)
    tap('All Muscles', scroll=False)
    expect(shows('AI Workout Analysis'), 'workouts have an analysis of their own')
    tap('Expand AI Workout Analysis', scroll=False)
    expect(shows('Copy Prompt'), 'which works without a key as well')
    shot('84e_ai', log=True)
    tap('Collapse AI Workout Analysis')
    expect(shows('Sets per Muscle') and shows('Balance') and shows('Load & Recovery'), 'volume, balance and load are on one page')
    shot('84d_balance', log=True)
    expect(shows('Consistency') and shows('Latest Records'), 'and so are consistency and records')
    for button, inside in (('All Records', 'heaviest first'), ('Open Consistency', 'Longest streak'), ('Open Load & Recovery', 'Measured')):
        part('Workouts', 'Analysis')
        tap(button) if button != 'All Records' else tap('All Records', scroll=False)
        time.sleep(1.2)
        expect(shows(inside, True), f'{button} leads deeper')
        back()
        expect(lit('Analysis'), 'and back to the analysis')
    part('Workouts', 'Programs')
    expect(shows('Create a Routine') or shows('Routines'), 'programs and routines are one page')
    shot('84_programs', log=True)
    part('Workouts', 'Cardio')
    expect(find('Add an activity') and find('This Week'), 'cardio is a part of Workouts')
    shot('84_cardio', log=True)
    # What the next step would be, and effort for a set
    sh(f'am force-stop {PKG}')
    sql(f"DELETE FROM SetEntry WHERE date='{check_food.today()}'")
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    fresh()
    settings_page('Workout Defaults')
    tap('RPE', scroll=False)
    fresh()
    open_log()
    shot('85_empty', log=True)
    tap('Add exercise', scroll=False)
    time.sleep(1)
    shot('85_browser', log=True)
    fill(0, 'pulldown')
    hide_keyboard()
    tap('Lat Pulldown', scroll=False)
    time.sleep(1.5)
    expect(shows('Try ', False) and find('Use'), 'the last workout leads to a suggestion')
    shot('85_track', log=True)
    tap('Use', scroll=False)
    tap('RPE not rated')
    tap('RPE 8', scroll=False)
    tap('Save', scroll=False)
    time.sleep(1.5)
    expect(count("SetEntry WHERE exercise='Lat Pulldown' AND rpe=8.0") == 1, 'a set keeps its effort')
    # The first rest is when Android asks about notifications
    for no in ('Don’t allow', "Don't allow"):
        if find(no):
            tap(no, scroll=False)
            time.sleep(1)
    tap('Show more', scroll=False)
    time.sleep(0.8)
    tap('Plates')
    expect(shows('Each side', False), 'the plates are worked out while logging')
    alive('training')


def exercises_and_muscles():
    """Finding an exercise by its muscle, setting what it works, deleting it and taking that back."""
    fresh()
    open_log()
    tap('Add exercise', scroll=False)
    time.sleep(1)
    expect(find('Exercises for Chest') and find('Exercises for Lats'), 'the body is there right away, front and back')
    tap('Abs', scroll=False)
    time.sleep(1)
    expect(chip('Abs') and find('Mainly Abs') and find('Cable Crunch'), 'a chip picks its muscles on the body and in the list')
    shot('85_chip', log=True)
    tap('Abs', scroll=False, n=1)
    time.sleep(1)
    expect(chip('All') and find('Recent'), 'and the same chip again lets go')
    tap('Exercises for Glutes', scroll=False)
    time.sleep(1.5)
    expect(chip('Legs: Glutes') and find('Mainly Glutes'), 'a muscle on the body brings its chip into view')
    shot('85_body_tap', log=True)
    sh('input swipe 540 1700 540 900 400')
    time.sleep(1)
    expect(find('Exercises for Lats'), 'and the body stays while the list scrolls')
    shot('85_scrolled', log=True)
    tap('Exercises for Glutes', scroll=False)
    time.sleep(1)
    expect(find('Recent'), 'the same muscle again shows everything')
    tap('By Muscle', scroll=False)
    time.sleep(1)
    shot('85_by_muscle', log=True)
    tap('Exercises for Lats', scroll=False)
    time.sleep(1)
    expect(chip('Back: Lats') and find('Lat Pulldown'), 'large, it does the same')
    tap('Back: Lats', scroll=False)
    time.sleep(1)
    expect(chip('All'), 'and its chip lets go as well')
    tap('By Muscle', scroll=False)
    fill(0, 'preacher curl')
    hide_keyboard()
    tap('Options for EZ-Bar Preacher Curl', scroll=False)
    tap('Muscles worked', scroll=False)
    time.sleep(1)
    expect(find('Main: Biceps', False), 'an exercise says what it works')
    tap('Triceps, ', exact=False, scroll=False)
    time.sleep(0.8)
    shot('85_muscles', log=True)
    tap('Save', scroll=False)
    time.sleep(1)
    expect('TRICEPS' in sql("SELECT main || helps FROM MuscleMap WHERE name LIKE '%preacher curl%'"), 'and it can be changed on the body')
    before = count("SetEntry WHERE exercise='EZ-Bar Preacher Curl'")
    tap('Options for EZ-Bar Preacher Curl', scroll=False)
    tap('Delete exercise', scroll=False)
    time.sleep(1)
    expect(shows('Keep', False), 'deleting asks what happens to the sets')
    shot('85_delete', log=True)
    tap('Delete', scroll=False)
    time.sleep(1.5)
    expect(count("Exercise WHERE name='EZ-Bar Preacher Curl' AND hidden=1") == 1 and count("SetEntry WHERE exercise='EZ-Bar Preacher Curl'") == before, 'the exercise is gone from the library and its sets stay')
    shot('85_undo', log=True)
    tap('Undo', scroll=False)
    time.sleep(1.5)
    expect(count("Exercise WHERE name='EZ-Bar Preacher Curl' AND hidden=1") == 0, 'and undo brings it back')
    alive('exercises and muscles')


def alarm():
    """An alarm that's set, tried, solved, and stopped in an emergency."""
    sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
    fresh()
    shows('Alarms, none is on')
    shot('90_home_none', log=True)
    tap('Alarms, none is on')
    time.sleep(1.5)
    expect(find("An alarm you can't sleep through"), 'the Sleep card leads right to the alarms')
    shot('90_alarm_empty', log=True)
    tap('Add an alarm', scroll=False)
    time.sleep(1.5)
    expect(find('New Alarm') and find('7:00 am') and find('Weekdays') and shows('Challenge') and shows('Snooze') and shows('Are You Still Up?') and shows('Sound') and shows('Vibration') and shows('Gets Louder'), 'one sheet has everything about an alarm')
    shot('90_alarm_sheet', log=True)
    tap('Save', scroll=False)
    time.sleep(1.5)
    expect(count('WakeAlarm WHERE active=1 AND minute=420 AND days=31') == 1 and f'{PKG}.WAKE' in sh('dumpsys alarm'), 'saving sets it, on weekdays')
    expect(shows('Rings in ', False), 'and it says when it rings')
    shot('90_alarm_list', log=True)
    tap('7:00 am', scroll=False)
    time.sleep(1.2)
    tap('Saturday')
    tap('Challenge')
    time.sleep(1)
    expect(find('Math') and shows('Scan a Barcode'), 'the challenge opens under its own row')
    shot('90_challenge', log=True)
    tap('Challenge')
    time.sleep(0.8)
    tap('Are You Still Up?')
    time.sleep(0.8)
    tap('10 min', scroll=False)
    tap('Gets Louder')
    time.sleep(0.8)
    tap('20 s')
    tap('Save', scroll=False)
    time.sleep(1.5)
    expect(count('WakeAlarm WHERE recheck=10 AND days=63') == 1 and 'wake_rise_' in sh(f'cat {DATA}/shared_prefs/settings.xml'), 'every change is kept with this alarm')
    back()
    time.sleep(1)
    card('Sleep')
    expect(find('Alarm at ', False), 'and the Sleep card says when it rings')
    shot('90_home_alarm', log=True)
    tap('Alarm at ', exact=False, scroll=False)
    time.sleep(1.2)
    tap('7:00 am', scroll=False)
    time.sleep(1.2)
    tap('Test Alarm')
    time.sleep(4)
    expect(find('Turn Off: Math') and find('Snooze 5 min (2 left)') and find('Emergency Stop'), 'it rings with everything on one screen')
    shot('91_ringing', log=True)
    back()
    expect(find('Turn Off: Math'), 'back does nothing while it rings')
    expect('fitdash' in sh('dumpsys activity services WakeService').lower(), 'as a service, so it goes on in the background')
    tap('Snooze 5 min (2 left)', scroll=False)
    time.sleep(2)
    expect(not find('Turn Off: Math') and 'SNOOZED' in sh(f'cat {DATA}/shared_prefs/settings.xml'), 'a snooze puts it off')
    # Its time has come: as if five minutes had passed
    sh(f'am force-stop {PKG}')
    sh(f"sed -i -E 's/(SNOOZED[|][0-9]+[|])[0-9]+/\\11/' {DATA}/shared_prefs/settings.xml")
    launch()
    time.sleep(3)
    expect(find('Snooze 5 min (1 left)') or find('Good morning'), 'and with the app closed meanwhile, it goes on')
    if not find('Turn Off: Math'):
        sh(f'am start -n {PKG}/.WakeActivity')
        time.sleep(2)
    tap('Turn Off: Math', scroll=False)
    time.sleep(1)
    shot('91_puzzle', log=True)
    for n in range(3):
        text = next((x[0] for x in nodes() if x[0].endswith(' =')), '')
        a, b = (int(x) for x in re.findall(r'\d+', text)[:2]) if re.findall(r'\d+', text) else (0, 0)
        expect(find(f'{n + 1} of 3') and a > 0, f'sum {n + 1}: {text}')
        for k in str(a + b):
            # The key and not the answer above it, which reads the same when a digit comes twice
            tap_last(k)
        tap('OK', scroll=False)
        time.sleep(1)
    time.sleep(1.5)
    expect(not find('3 of 3') and 'wake_now' not in sh(f'cat {DATA}/shared_prefs/settings.xml'), 'three sums turn it off')
    expect(count('WakeAlarm WHERE active=1') == 1, 'and trying it leaves the alarm set')
    fresh()
    settings_page('Sleep & Bedtime')
    expect(shows('Target bedtime') and not find('Challenge'), 'the bedtime page is about the bedtime')
    tap('Alarms')
    time.sleep(1)
    tap('7:00 am', scroll=False)
    time.sleep(1.2)
    tap('Test Alarm')
    time.sleep(3)
    tap('Emergency Stop', scroll=False)
    time.sleep(1)
    shot('91_emergency', log=True)
    expect(find('without the task in', False), 'there is a slow way out')
    time.sleep(31)
    tap('Stop the Alarm', scroll=False)
    time.sleep(2)
    expect('wake_now' not in sh(f'cat {DATA}/shared_prefs/settings.xml'), 'which always works')
    alive('the alarm')


def drive():
    """Google Drive without a client ID: off, with a reason and a guide, and never a crash."""
    fresh()
    settings_page('Backup & Sync')
    expect(find('Continue with Google') and shows('Not configured in this build', False), 'the button is off and says why')
    shot('92_drive', log=True)
    tap('Setup Guide')
    time.sleep(1)
    expect(shows('com.example.fitdash') and shows('SHA-1') and shows('Web client ID'), 'the guide has what Google asks for')
    shot('92_drive_guide', log=True)
    fill_in('Web client ID', '123456789012-abcdefghij0123456789.apps.googleusercontent.com')
    expect(shows('Continue with Google is on now', False), 'and takes a client ID')
    tap('Close', scroll=False)
    tap('Continue with Google')
    time.sleep(6)
    alive('signing in with a client ID that Google does not know')
    shot('92_drive_refused')
    back()
    fresh()
    settings_page('Backup & Sync')
    expect(shows('Import CSV') and shows('Export CSV') and shows('Back Up'), 'files on the phone work as before')
    alive('backups')


def routine(monday, weekday):
    """Two days of a routine, and a program that has the first of them today."""
    sql("INSERT INTO Routine(id,name,position) VALUES(50,'Upper Lower',1); INSERT INTO RoutineDay(id,routineId,name,position) VALUES(51,50,'Upper',1),(52,50,'Lower',2); "
        "INSERT INTO RoutineExercise(dayId,exercise,category,position,superset,sets) VALUES(51,'Flat Barbell Bench Press','Chest',1,0,''),(51,'Barbell Row','Back',2,0,''),(52,'Barbell Squat','Legs',1,0,'185x5;185x5;185x5'),(52,'Seated Leg Curl','Legs',2,0,'')")
    sql(f"INSERT INTO Program(id,name,start,weeks,active,note) VALUES(60,'Winter Base','{monday}',4,1,''); INSERT INTO ProgramDay(id,programId,week,weekday,routineDayId,phase,target) VALUES(61,60,1,{weekday},51,'','')")


def rest(on):
    """Starts or stops a rest from outside. While the seconds tick, the screen can't be read as text, so then there are only pictures."""
    sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
    sh(f'am broadcast -n {PKG}/.RestReceiver -a com.example.fitdash.REST_' + ('RESUME' if on else 'STOP'))
    time.sleep(2)


def program():
    """A program from a routine: next to it, in the log and on the calendar, and started from there. And the routine is changed where it is."""
    sh(f'am force-stop {PKG}')
    today = check_food.today()
    monday = str(datetime.date.fromisoformat(today) - datetime.timedelta(days=datetime.date.fromisoformat(today).weekday()))
    weekday = datetime.date.fromisoformat(today).weekday() + 1
    sql(f"DELETE FROM SetEntry WHERE date='{today}'")
    routine(monday, weekday)
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    fresh()
    part('Workouts', 'Programs')
    expect(find('Winter Base') and find('Planned for today') and shows('Upper Lower') and shows('Works ', False), 'the program and its routine are on one page')
    up()
    shot('86_program', log=True)
    tap('Upper Lower')
    time.sleep(1)
    expect(find('2 days, ', False) and shows('Add Exercises') and find('Barbell Row'), 'the routine opens to be changed right there')
    shot('86_routine', log=True)
    tap('Barbell Squat')
    expect(find('Edit sets') and find('Remove from Lower'), 'each exercise has its options')
    tap('Close', scroll=False)
    tap_last('Add Exercises')
    time.sleep(1)
    fill(0, 'leg press')
    hide_keyboard()
    tap('Leg Press')
    shot('86_pick', log=True)
    tap('Add 1 to Lower', scroll=False)
    time.sleep(1)
    expect(count("RoutineExercise WHERE dayId=52 AND exercise='Leg Press'") == 1 and shows('Leg Press'), 'and new ones come from the same list as in the log')
    back()
    expect(lit('Programs'), 'back leads to all of them')
    part('Workouts')
    expect(find('Start This Workout') and find('Winter Base'), 'the log has it on its day')
    shot('86_planned', log=True)
    tap('Today', scroll=False)
    expect(find('Days in gold are planned in your program.'), 'and the calendar marks it')
    shot('86_calendar', log=True)
    tap('Close', scroll=False)
    tap('Start This Workout')
    time.sleep(1.5)
    expect(count(f"SetEntry WHERE date='{today}' AND exercise='Barbell Row' AND done=0") > 0 and sql('SELECT done FROM ProgramDay WHERE id=61') == today, 'starting it fills the workout')
    expect(not find('Start This Workout') and find('Upper') and find('0 / 2 exercises done'), 'once, and the day is called after it')
    shot('86_session', log=True)
    tap('Upper', scroll=False)
    time.sleep(1)
    expect(find('Total sets') and find('Projected volume') and shows('Muscles Hit Today'), 'a tap shows what the day adds up to')
    shot('86_session_sheet', log=True)
    tap('Close', scroll=False)
    tap('Flat Barbell Bench Press', scroll=False)
    time.sleep(1.5)
    tap('Save', scroll=False)
    time.sleep(2)
    shot('86_rest_exercise', log=True)
    # Swiped down by its place, because nothing can be read while the seconds tick
    sh(f'input swipe 400 {bars_top() - 100} 400 2390 250')
    time.sleep(1.5)
    counting = lambda: int((re.search(r'rest_ends" value="(\d+)', sh(f'cat {DATA}/shared_prefs/settings.xml')) or [0, 0])[1])
    expect(find('Show the rest timer') and counting() > 0, 'a swipe puts the rest away, and it goes on')
    shot('86_rest_away', log=True)
    tap('Show the rest timer', scroll=False)
    shot('86_rest_back')
    rest(False)
    expect(not find('Skip the rest') and not find('Show the rest timer') and find('Track'), 'and it goes away when it is over')
    back()
    rest(True)
    shot('86_rest_log', log=True)
    rest(False)
    alive('the program')


def progress_parts():
    part('Progress', 'Body')
    expect(find('Lean mass') and shows("Where It's Heading"), 'the body has its trend and where it goes')
    expect(shows('Measurements') and shows('Progress Photos'), 'with measurements and photos')
    shot('87_body', log=True)
    tap('Add a Measurement')
    time.sleep(1)
    tap('Waist')
    fill_in('Size (in)', '33.5')
    tap('Save', scroll=False)
    time.sleep(1)
    expect(count("Tracked WHERE kind='measure:Waist' AND value=33.5") == 1, 'a measurement is saved')
    tap('Close', scroll=False)
    back()
    expect(shows('33.5 in'), 'and shows on the body page')
    part('Progress', 'Strength')
    expect(shows('Progression') and shows('Latest Records'), 'strength has its lines and records')
    up()
    shot('87_strength', log=True)
    part('Progress', 'Review')
    expect(find('Your ', False) and shows('Export CSV'), 'looking back has the year and reports')
    up()
    shot('87_review', log=True)
    tap('Your ', exact=False)
    time.sleep(1)
    expect(shows('Share'), 'the year has its page')
    back()
    expect(find('Review'), 'and leads back')
    fresh()
    tap('Search everything', scroll=False)
    fill(0, 'protein goal')
    hide_keyboard()
    expect(shows('Calories & Macros'), 'the search on Home finds a setting')
    alive('progress')


PARTS = (('Food', ('Diary', 'Nutrition', 'Recipes')), ('Workouts', ('Log', 'Programs', 'Analysis', 'Cardio')), ('Progress', ('Overview', 'Body', 'Strength', 'Review')), ('Health', ('Recovery', 'Sleep', 'Vitals', 'Wellness')))


def sideways():
    """Every part of every tab with the phone turned, and turned back. Nothing closes, and the part that was open stays open."""
    for tab, names in PARTS:
        part(tab)
        for name in names:
            open_tab(name)
            time.sleep(1)
            turned(True)
            alive(f'{tab}, {name}, turned')
            expect(lit(name), f'{tab}, {name} stays open when turned: {texts()[:6]}')
            if name in ('Analysis', 'Recovery'):
                shot(f'87_turned_{name.lower()}', log=True)
            turned(False)


def dashboard_cards():
    """Presets, the new cards, palettes in the signature look, and everything still there after a restart."""
    fresh()
    settings_page('Dashboard Cards')
    tap('General Health')
    shot('89_cards', log=True)
    fresh()
    expect(shows('Collapse Recovery') and shows('Collapse Micronutrients'), 'a preset changes the cards')
    up()
    shot('89_health', log=True)
    tap('Recovery', scroll=False)
    time.sleep(1.5)
    expect(find('Collapse Recovery') and find('Collapse Recovery')[3] < 900 and find('Open Recovery'), 'a new tile leads to its own card')
    fresh()
    settings_page('Dashboard Cards')
    tap('Standard')
    back()
    up()
    tap('Ocean colors')
    time.sleep(1)
    fresh()
    shot('89_ocean', log=True)
    expect(find('Strength') and shows('Trends & Body Composition'), 'the signature look wears a palette')
    fresh()
    tap('Settings')
    up()
    tap('Appearance')
    tap('Original colors')
    alive('the dashboard cards')


def look_at(l, t, r, b):
    """This part of the screen, in grays."""
    return Image.open(io.BytesIO(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)).convert('L').crop((l, t, r, b))


def slots(before, after, n=8):
    """In how many of the columns of a chart something is different."""
    wide = before.width // n
    return sum(sum(1 for a, z in zip(before.crop((i * wide, 0, (i + 1) * wide, before.height)).getdata(), after.crop((i * wide, 0, (i + 1) * wide, after.height)).getdata()) if abs(a - z) > 40) > 60 for i in range(n))


def meals_and_recipes():
    """A meal with another name keeps its foods, and foods that are eaten together go into the diary with one tap."""
    foods = sql("SELECT count(*) FROM FoodLogEntry WHERE meal='Lunch'")
    fresh()
    settings_page('Meals')
    tap('Lunch', scroll=False)
    fill(0, 'Midday Meal')
    hide_keyboard()
    tap('Save', scroll=False)
    time.sleep(1)
    expect(find('Midday Meal') and not find('Lunch'), 'a meal can be renamed')
    check_food.open_diary()
    expect(shows('Midday Meal') and sql("SELECT count(*) FROM FoodLogEntry WHERE meal='Lunch'") == foods, 'and keeps its foods')
    sh(f'am force-stop {PKG}')
    sql("INSERT INTO SavedRecipe(id,name,servings,lastUsed,uses,kind) VALUES(70,'Usual Breakfast',1,0,0,'MEAL'),(71,'Rice Bowl',2,0,0,'RECIPE'); INSERT INTO RecipeIngredient(recipeId,position,name,amountText,grams,kcal,protein,carbs,fat) "
        "VALUES(70,0,'Oats','80 g',80,300,10,54,5),(70,1,'Eggs','2 pcs',110,155,13,1,11),(71,0,'Rice','200 g',200,260,5,56,1)")
    # And some days before this one, for the week and the month
    now = datetime.date.fromisoformat(check_food.today())
    for back_by, kcal in ((1, 1842), (2, 1507), (3, 2105), (5, 990)):
        put('FoodLogEntry', date=str(now - datetime.timedelta(days=back_by)), meal='Dinner', name='Earlier Dinner', source='LOCAL', amount=100, unit='GRAM', amountText='100 g', grams=100, kcal=kcal, protein=kcal / 20, carbs=kcal / 10, fat=kcal / 22.5, at=1)
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    part('Food', 'Recipes')
    expect(find('Rice Bowl') and not find('Usual Breakfast'), 'recipes and meals are apart')
    tap('Meals', scroll=False)
    time.sleep(1)
    expect(find('Usual Breakfast') and find('Oats, Eggs'), 'a meal shows its foods')
    shot('88_meals', log=True)
    tap('Log Usual Breakfast', scroll=False)
    time.sleep(1.5)
    expect(count("FoodLogEntry WHERE name IN ('Oats','Eggs')") == 2 and sql("SELECT count(DISTINCT scan) FROM FoodLogEntry WHERE name IN ('Oats','Eggs')") == '1', 'one tap logs all of them, on one plate')
    tap('Foods', scroll=False)
    time.sleep(1)
    shot('88_foods', log=True)
    tap('Recipes', scroll=False, n=1)
    time.sleep(1)
    tap('Rice Bowl')
    time.sleep(1)
    shot('88_recipe', log=True)
    tap('Add to Shopping List')
    time.sleep(1)
    expect(sql('SELECT name,amount FROM ShoppingItem') == 'Rice|200 g', 'a recipe fills the shopping list')
    back()
    # The week in numbers
    part('Food', 'Nutrition')
    for name in ('Calories', 'Nutrients', 'Macros'):
        tap(name, scroll=False)
        time.sleep(0.8)
        shot('88_day_' + name.lower(), log=True)
        # The words between the arrows open the choice
        expect(not find('Day'), 'the day has a name of its own')
        tap('Today', scroll=False)
        time.sleep(0.8)
        expect(find('Day') and find('Week') and find('Pick Date…'), f'{name}: day, week and a date are behind one control')
        if name == 'Macros':
            shot('88_period', log=True)
        tap('Week', scroll=False)
        time.sleep(1.2)
        shot('88_week_' + name.lower(), log=True)
        expect(find('This Week') and not find('Week') and lit(name), f'{name} has its week')
        if name != 'Nutrients':
            # A tap anywhere on it puts the numbers on all of them
            monday = now - datetime.timedelta(days=now.weekday())
            logged = int(sql(f"SELECT count(DISTINCT date) FROM FoodLogEntry WHERE date BETWEEN '{monday}' AND '{now}'"))
            l, t, r, b = find('Average, ', False)[5]
            before = look_at(l, t, r, b)
            touch(l + 30, b - 200)
            shot('88_bars_' + name.lower(), log=True)
            expect(slots(before, look_at(l, t, r, b)) == logged + 1, f'{name}: a tap at its edge puts a number on each of the {logged} bars and the average: {slots(before, look_at(l, t, r, b))}')
            touch((l + r) // 2, t + 40)
            time.sleep(0.8)
            expect(slots(before, look_at(l, t, r, b)) == 0, 'and another one somewhere else takes them away')
        tap('This Week', scroll=False)
        time.sleep(0.8)
        tap('Day', scroll=False)
        time.sleep(0.8)
    tap('Nutrients', scroll=False)
    time.sleep(0.8)
    expect(find('Protein') and find('Fiber') and shows('Vitamin C') and shows('Folate'), 'every nutrient is in the table, also the ones nothing lists')
    up()
    tap('Protein', scroll=False)
    time.sleep(1)
    expect(find('Highest in Protein') and find('Goal') and shows('Last 30 Days'), f'a nutrient opens its meals and foods: {texts()[:16]}')
    shot('88_nutrient', log=True)
    tap('Close', scroll=False)
    # The summary in the diary leads to the part it's about
    for half, name in (('Macros', 'Macros'), ('Calories', 'Calories')):
        part('Food')
        tap(half, scroll=False)
        time.sleep(1)
        expect(lit(name) and lit('Nutrition'), f'{half} in the diary opens {name}')
    # The muscle map on a tablet has both sides next to each other
    sh('wm size 1600x2560; wm density 320')
    time.sleep(4)
    part('Workouts', 'Analysis')
    time.sleep(3)
    expect(find('Chest, ', False) and find('Lats, ', False), 'a wide screen shows both sides at once')
    shot('88_tablet', log=True)
    sh('wm size reset; wm density reset')
    time.sleep(4)
    fresh()
    settings_page('Meals')
    tap('Midday Meal', scroll=False)
    fill(0, 'Lunch')
    hide_keyboard()
    tap('Save', scroll=False)
    alive('meals and recipes')


def upgraded():
    """Installs this version over the last release, with data in it. Run on its own, because it starts with a clean phone."""
    old = os.environ.get('OLD_APK')
    if not old:
        return fail('no earlier version to start from')
    adb('uninstall', PKG)
    # Android's own Health Connect service can fall over when an app it knows is taken away, and takes the phone with it for a moment
    time.sleep(25)
    adb('wait-for-device')
    answer = adb('install', old)
    if 'Success' not in answer:
        print('note: the first try to install the last release said:', answer.strip()[-200:])
        time.sleep(40)
        answer = adb('install', old)
    expect('Success' in answer, f'the last release installs: {answer.strip()[-80:]}')
    launch()
    skip_setup()
    seed()
    launch()
    sets = count('SetEntry')
    sh(f'am force-stop {PKG}')
    sh(f"sqlite3 {DB} \"INSERT INTO FoodLogEntry(date,meal,name,brand,source,amount,unit,amountText,grams,kcal,protein,carbs,fat,note,at,run,wasteGrams) VALUES('{check_food.today()}','Dinner','Old Adobo','','LOCAL',100,'GRAM','100 g',100,250,20,5,15,'',1,0,0)\"; chown $(stat -c %u:%g {DATA}/databases) {DB}*")
    result = adb('install', '-r', sys.argv[1])
    expect('Success' in result, f'this version installs over it with the same signature: {result.strip()[-60:]}')
    tags = sql('SELECT sessionRole,roleFrom,count(*) FROM SetEntry GROUP BY 1,2')
    launch()
    expect(find('Settings'), 'and opens')
    expect(sql('SELECT sessionRole,roleFrom,count(*) FROM SetEntry GROUP BY 1,2') == tags, f'every tag is as it was: {tags}')
    expect(sql('PRAGMA user_version') == '14', f"the data is brought up to date: {sql('PRAGMA user_version')}")
    expect(count('SetEntry') == sets and count("FoodLogEntry WHERE name='Old Adobo' AND meal='Dinner'") == 1, 'with everything in it')
    check_food.open_diary()
    expect(shows('Old Adobo'), 'and the food is in the diary')
    shot('79_upgraded', log=True)
    alive('the upgrade')


def put(table, **values):
    """Adds a row to a table of whatever version of the app. Columns this version doesn't have are left out, and what it insists on is empty."""
    row = {}
    for line in sql(f'PRAGMA table_info({table})').splitlines():
        _, name, kind, must, default, key = line.split('|')[:6]
        if name in values:
            row[name] = values[name]
        elif must == '1' and not default and key == '0':
            row[name] = '' if 'TEXT' in kind.upper() else 0
    cells = ','.join("'" + v + "'" if isinstance(v, str) else str(v) for v in row.values())
    sh(f"sqlite3 {DB} \"INSERT INTO {table}({','.join(row)}) VALUES({cells})\"")


def everything():
    """All that's saved, as {table: (its columns, its rows)}."""
    tables = [t for t in sql("SELECT name FROM sqlite_master WHERE type='table'").splitlines() if not t.startswith(('android_', 'room_', 'sqlite_'))]
    kept = {}
    for t in tables:
        columns = [line.split('|')[1] for line in sql(f'PRAGMA table_info({t})').splitlines()]
        kept[t] = (columns, rows_of(t, columns))
    return kept


def rows_of(table, columns):
    return sorted(sh(f"sqlite3 {DB} \"SELECT {','.join('quote(' + c + ')' for c in columns)} FROM {table}\"").strip().splitlines())


def older():
    """People don't install every release. This one also has to open what each of the earlier ones left behind, with all of it still there."""
    apks = sorted(glob.glob('older/*.apk'))
    expect(len(apks) >= 5, f'there are older releases to start from: {apks}')
    for old in apks:
        name = os.path.basename(old)[:-4]
        adb('uninstall', PKG)
        time.sleep(15)
        adb('wait-for-device')
        expect('Success' in adb('install', old), f'{name} installs')
        # Without a network it can't offer an update on top of everything
        sh('svc wifi disable; svc data disable')
        launch()
        skip_setup()
        expect(find('Settings'), f'{name} opens on this Android')
        before = sql('PRAGMA user_version')
        sh(f'am force-stop {PKG}')
        day = check_food.today()
        put('SetEntry', date=day, exercise='Old Row', category='Back', weight=100, reps=5, position=1, done=1, sessionRole='PRIMARY', roleFrom='YOU')
        put('SavedRecipe', name='Old Stew', servings=2, lastUsed=1, uses=1, kind='RECIPE')
        put('FoodLogEntry', date=day, meal='Dinner', name='Old Adobo', source='LOCAL', amount=100, unit='GRAM', amountText='100 g', grams=100, kcal=250, protein=20, carbs=5, fat=15, at=1)
        put('BodyEntry', date=day, weight=171.4, fat=17.5, source='You')
        sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
        remember_setting(goal_weight='158.5')
        put_in = {t: count(where) for t, where in (('SetEntry', "SetEntry WHERE exercise='Old Row'"), ('SavedRecipe', "SavedRecipe WHERE name='Old Stew'"), ('FoodLogEntry', "FoodLogEntry WHERE name='Old Adobo'"), ('BodyEntry', 'BodyEntry WHERE weight=171.4'))}
        expect(set(put_in.values()) == {1}, f'{name} has a workout, a recipe, a dinner and a weigh-in, in version {before} of the data: {put_in}')
        # It has to be able to open that itself
        launch()
        expect(find('Settings'), f'{name} opens with them')
        sh(f'am force-stop {PKG}')
        if name == 'v1.0.7':
            # Someone may have been through 1.1.1 on the way here. It couldn't open this data, and closed each time.
            expect('Success' in adb('install', '-r', 'older/v1.1.1.apk'), f'1.1.1 installs over {name}')
            launch()
            launch()
            print(f"note: 1.1.1 {'opens' if sh(f'pidof {PKG}').strip() else 'closes'} after {name}, with version {sql('PRAGMA user_version')} of the data")
            sh(f'am force-stop {PKG}')
            # That was its own crash. From here on, every crash is this version's.
            adb('logcat', '-c')
        had = everything()
        expect('Success' in adb('install', '-r', sys.argv[1]), f'this version installs over {name}')
        launch()
        expect(find('Settings') and not find("couldn't open", False) and not find("can't read", False), f'and opens after {name}')
        expect(sql('PRAGMA user_version') == '14' and sql('PRAGMA integrity_check') == 'ok', f"{name}: the data is brought up to date, and sound: {sql('PRAGMA user_version')}")
        # The app was open for a moment and may have added to it, but nothing that was there can be gone or different
        lost = {}
        for table, (columns, rows) in had.items():
            now = [line.split('|')[1] for line in sql(f'PRAGMA table_info({table})').splitlines()]
            same = [c for c in columns if c in now]
            if same != columns:
                lost[table] = f'columns {[c for c in columns if c not in now]}'
            gone = [x for x in rows if x not in rows_of(table, columns)] if same == columns else []
            if gone:
                lost[table] = gone[:3]
        expect(not lost, f'{name}: all {sum(len(r) for _, r in had.values())} rows in {len(had)} tables are as they were: {lost}')
        expect(setting('goal_weight') == '158.5', f'{name}: and so are the settings')
        expect(count("SetEntry WHERE exercise='Old Row' AND roleFrom='YOU'") == 1 and count("SavedRecipe WHERE name='Old Stew' AND kind='RECIPE'") == 1, f'{name}: the workout has its tag and the recipe is a recipe')
        check_food.open_diary()
        expect(shows('Old Adobo'), f'{name}: the dinner is in the diary')
        up()
        open_tab('Recipes')
        time.sleep(1.5)
        expect(shows('Old Stew'), f'{name}: the recipe is with the recipes')
        launch()
        fresh()
        open_log()
        expect(shows('Old Row'), f'{name}: the workout is in the log')
        fresh()
        alive(f'the update from {name}')
        sh('svc wifi enable; svc data enable')


def crash_log():
    """What happens after FitDash closed by itself. The trouble is made up here, because the app has no button for it."""
    fresh()
    settings_page('Crash Log')
    expect(find('No crashes'), f'with no crash and no trouble so far, the log says so: {texts()[:20]}')
    shot('90_none')
    sh(f'am force-stop {PKG}')
    folder = f'{DATA}/files/crashes'
    now = int(sh('date +%s%3N').strip() or 0)
    sh(f"mkdir -p {folder}; printf 'Closed 2 s after it was opened\\nFitDash 1.1.1\\nTest phone\\nThread main\\n\\njava.lang.IllegalStateException: Made up for this check' > {folder}/{now}.crash; printf '{now}\\n{now}\\n' > {folder}/early")
    sh(f'chown -R $(stat -c %u:%g {DATA}/files) {folder}')
    launch()
    expect(find("FitDash couldn't open") and find('Open in Safe Mode') and find('Save a Backup') and find('Copy Crash Log'), f'after failing to open twice, a plain page comes instead: {texts()[:12]}')
    shot('90_recovery', log=True)
    tap('Open in Safe Mode', scroll=False)
    time.sleep(4)
    expect(find('Settings'), 'safe mode opens the app')
    shot('90_safe', log=True)
    settings_page('Crash Log')
    expect(find('Closed 2 s after it was opened') and shows('Safe mode is on', False), 'with what went wrong in the log')
    tap('Closed 2 s after it was opened', scroll=False)
    expect(shows('Made up for this check', False), 'and its details')
    shot('90_crash_log', log=True)
    sh(f'am force-stop {PKG}')
    launch()
    expect(find('Settings') and not find("FitDash couldn't open"), 'and the next start is an ordinary one')
    # Data nothing can open, which is what a failed update looks like
    sh(f'am force-stop {PKG}')
    sql('DROP TABLE SavedRecipe')
    sql('CREATE TABLE SavedRecipe (id INTEGER PRIMARY KEY)')
    sql('PRAGMA user_version = 13')
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    launch()
    expect(find("FitDash can't read your data") and find('Save a Copy of My Data') and sh(f'pidof {PKG}').strip(), f'data that can\'t be opened gets a page that says so: {texts()[:12]}')
    shot('90_data', log=True)
    adb('uninstall', PKG)
    adb('install', sys.argv[1])


def rings():
    """RingConn's page, as far as it goes without a ring."""
    fresh()
    settings_page('RingConn')
    expect(find('Nothing from RingConn yet') or find('Checking…'), f'without a ring it says that nothing came: {texts()[:8]}')
    shot('91_ring', log=True)
    expect(shows('Open RingConn') and shows('Put RingConn First') and shows('stay in RingConn', False), 'and how to connect, and what does not come along')
    tap('Type In a Reading')
    time.sleep(1)
    fill(0, '62')
    hide_keyboard()
    tap('Save', scroll=False)
    time.sleep(1)
    expect(sql("SELECT value FROM DailyMetric WHERE kind='" + sql("SELECT kind FROM DailyMetric ORDER BY at DESC LIMIT 1") + "' ORDER BY at DESC LIMIT 1").startswith('62'), 'a reading can be typed in')


def set_order():
    """The page of an exercise: what it works, and moving its sets."""
    fresh()
    sh(f'am force-stop {PKG}')
    day = check_food.today()
    sql(f"DELETE FROM SetEntry WHERE date='{day}'")
    for i, (w, r, warm) in enumerate([(45, 10, 1), (185, 8, 0), (190, 6, 0), (195, 5, 0)]):
        sql(f"INSERT INTO SetEntry(date,exercise,category,weight,reps,notes,position,superset,done,sessionRole,roleFrom,warmup) VALUES('{day}','Lat Pulldown','Back',{w},{r},'',1,0,1,'NONE','AUTO',{warm})")
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    launch()
    open_log()
    tap('Lat Pulldown', scroll=False)
    time.sleep(1.5)
    expect(find('Lats') and find('Best 195 lbs × 5', False) and find('W'), f'the exercise opens with what it works, where you stand and its sets: {texts()[:20]}')
    shot('92_exercise', log=True)
    tap('Show more', scroll=False)
    time.sleep(0.8)
    expect(find('Personal records') and find('Rest timer') and find('Plate calculator') and find('Est. 1RM'), 'the rest is one tap away')
    shot('92_more', log=True)
    tap('Show less', scroll=False)
    time.sleep(0.8)
    up_a_bit = lambda: sh('input swipe 540 1700 540 1000 450')
    up_a_bit()
    time.sleep(1)
    expect(find('W') and find('1') and find('3') and not find('4'), 'a warm-up is W, and the first real set is number 1')
    expect(not find('Rest after', False) and not find('Move', False), 'a set has nothing on it but itself and its tick')
    order = lambda: sql(f"SELECT CAST(weight AS INTEGER) FROM SetEntry WHERE date='{day}' ORDER BY id").split()
    a, z = find('195 lbs × 5'), find('185 lbs × 8')
    # The last one, held and then dragged above the first real one
    sh(f'input motionevent DOWN {a[2]} {a[3]}')
    time.sleep(0.9)
    steps = 14
    for i in range(1, steps + 1):
        sh(f'input motionevent MOVE {a[2]} {a[3] + (z[3] - 60 - a[3]) * i // steps}')
    shot('92_dragging')
    sh(f'input motionevent UP {a[2]} {z[3] - 60}')
    time.sleep(1.5)
    expect(order() == ['45', '195', '185', '190'], f'a set is dragged to another place: {order()}')
    shot('92_moved', log=True)
    tap('195 lbs × 5', scroll=False)
    time.sleep(0.8)
    expect(find('Update') and find('Move down'), 'a tap opens it for changes')
    shot('92_selected', log=True)
    tap('Move down', scroll=False)
    time.sleep(1.2)
    expect(order() == ['45', '185', '195', '190'], f'and buttons move it too: {order()}')
    # Swiped away, and back again
    last = find('190 lbs × 6')
    sh(f'input swipe 900 {last[3]} 180 {last[3]} 500')
    time.sleep(1.5)
    shot('92_swiped', log=True)
    expect(order() == ['45', '185', '195'] and find('Undo'), f'a long swipe deletes a set: {order()}')
    tap('Undo', scroll=False)
    time.sleep(1.5)
    expect(order() == ['45', '185', '195', '190'], f'and it can be taken back: {order()}')
    alive('the order of the sets')


if __name__ == '__main__':
    boot()
    print(adb('install', sys.argv[1]))
    launch()
    if sys.argv[2:] != ['setup']:
        skip_setup()
    # Split up, so each part is done within a quarter of an hour
    parts = {'credits': (credits,), 'update': (update, credits), 'app': (seed, dashboard, strength, history, profile, settings, apps, widgets, reminder),
             'looks': (seed, macros, looks, exercises),
             'glass': (seed, glass, glass_log, glass_pages),
             'you': (seed, material),
             'timer': (seed, timer),
             'food': (seed, check_food.diary, check_food.waste, check_food.over, check_food.quick, check_food.repair),
             'meals': (seed, check_food.diary, check_food.drafts, check_food.references, check_food.again),
             'data': (seed, check_food.diary, check_food.scanner, check_food.sharing, check_food.imports),
             'scan': (seed, dexa_data, check_food.labels, check_food.usda),
             'ai': (seed, check_food.angles, check_food.pieces, check_food.background),
             'setup': (check_setup.guide,),
             'upgrade': (older,),
             'phone': (seed, lambda: check_phone.every_look(), lambda: check_phone.every_page(PARTS), check_phone.saying_no, check_phone.no_trouble),
             'trackers': (upgraded, superset, home_day, food_parts, health_parts),
             'training': (seed, workout_parts, exercises_and_muscles, program, progress_parts, set_order),
             'alarm': (seed, alarm, drive),
             'places': (seed, dashboard_cards, check_food.plates, meals_and_recipes, sideways, rings, crash_log)}
    for step in parts[sys.argv[2]] if len(sys.argv) > 2 else dict.fromkeys(sum((parts[p] for p in ('app', 'looks', 'glass', 'food', 'meals', 'data')), ())):
        try:
            step()
        except Exception:
            traceback.print_exc()
            fail(f'{step.__name__} stopped early')
    crashes = adb('logcat', '-d', '-s', 'AndroidRuntime:E')
    if 'IN SYSTEM PROCESS' in crashes:
        print('note: Android itself crashed on this emulator:\n' + '\n'.join(crashes.splitlines()[:16]))
    # Every crash names its process right under its first line. The system's own ones can mention the app as well.
    if f'Process: {PKG}' in crashes:
        # What went wrong, and which of the app's own lines it went through
        lines = [x.split('E AndroidRuntime: ')[-1] for x in crashes.splitlines()]
        fail('crash:\n' + '\n'.join([x for i, x in enumerate(lines) if i < 14 or PKG in x or 'Caused by' in x][:60]))
    print('\nPROBLEMS:' if problems else '\nEverything passed.', *problems, sep='\n- ')
    sys.exit(1 if problems else 0)
