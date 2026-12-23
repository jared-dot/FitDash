"""Installs the built APK on an emulator, adds sample workouts and walks through the app."""
import datetime, random, sys, time, traceback
from phone import *
import check_food, check_setup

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
    expect(not find('Copy prompt'), 'the coach starts collapsed')
    expect(shows('Workout Overdue', False), 'a missed workout is called out')
    tap('Expand coach')
    expect(shows('Copy prompt', False), 'the coach opens')
    expect(shows('Today', False) and shows('Week', False), 'the coach has Today and Week')
    shot('02_coach_open')
    tap('Collapse coach')
    for i, (card, inside) in enumerate([('Steps', '7-day average'), ('Sleep', 'Bedtime window'), ('Nutrition', 'Protein window'), ('Weight', '4-week trend')]):
        up()
        tap(card)
        expect(shows(inside), f'{card} opens')
        expect(not find('Walk window'), 'no walk window')
        expect(not find('Recent activities'), 'no activities until they are turned on')
        if card == 'Nutrition':
            expect(shows("Today's source") and shows('7-day average', False), 'Nutrition ends with the average and where the numbers are from')
            expect(not find('Open MyFitnessPal'), 'Nutrition has no button to another app')
            shows('Open Food Diary')
            source, button = find("Today's source"), find('Open Food Diary')
            expect(source and button and button[3] > source[3], 'its button is at the bottom, as on the other cards')
        shot(f'03_card_{i}_{card.lower()}')
        alive(card)


def strength():
    launch()
    up()
    tap('Strength Standards')
    expect(shows('Based on 3 of 6 lifts', False), 'the level comes from the lifts that were logged')
    shot('03a_standards')
    sh('input swipe 540 1500 540 700 300')
    time.sleep(1)
    shot('03b_standards_more')
    sh('input swipe 540 700 540 1700 200')
    time.sleep(1)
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


def fill_in(label, text, keyboard=False):
    """Fills the field with this label, wherever the panel has scrolled to. Closes the keyboard after, unless asked not to."""
    for swipe in ('', '540 1300 540 900 300', '540 1300 540 900 300', '540 700 540 1500 300', '540 700 540 1500 300'):
        if swipe:
            sh(f'input swipe {swipe}')
            time.sleep(0.8)
        spot = find(label)
        boxes = [x[5] for x in nodes() if 'EditText' in x[4]]
        for i, (l, t, r, b) in enumerate(boxes):
            if spot and l <= spot[2] <= r and t - 40 <= spot[3] <= b + 40:
                fill(i, text)
                if not keyboard:
                    back()
                return
    fail(f'no field called "{label}"')


def profile():
    sh(f'am force-stop {PKG}')
    launch()
    tap('Settings')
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
    # 69.1 is a percentage typed as pounds
    for label, number in (('Total weight on the report', '152.6'), ('Fat', '42.4'), ('Lean soft tissue', '69.1'), ('Bone', '4.9')):
        fill_in(label, number)
    tap('Save', scroll=False)
    time.sleep(1)
    expect(shows('Did you mean 69.1%? That', False), 'a percentage typed as pounds is caught')
    expect(sql('SELECT count(*) FROM BodyScan') == '0', "a scan that doesn't add up isn't saved")
    shot('09b_dexa')
    tap('Yes, use 69.1%', scroll=False)
    expect(shows('Fat-free mass: 110.3 lbs', False), 'saying yes makes it add up')
    shot('09b_dexa_fixed')
    tap('Save', scroll=False)
    expect(sql('SELECT totalWeightLbs,leanSoftTissueLbs,fatLbs,boneLbs FROM BodyScan') == '152.6|105.4|42.4|4.9', 'the scan is saved in pounds')
    tap('Log follow-up DEXA')
    for label, number in (('Total weight on the report', '150'), ('Fat', '36'), ('Lean soft tissue', '109'), ('Bone', '5')):
        fill_in(label, number)
    sh('input swipe 540 1300 540 800 300')
    time.sleep(1)
    # The keyboard is still open here, so this also checks that Save stays above it
    expect(shows('points body fat', False), 'a follow-up compares itself with the last scan')
    fill_in('Notes, optional', 'ok', keyboard=True)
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
    tap('Strength')
    tap('Open Workout Log')
    # The last workout is six days back
    for _ in range(6):
        tap('Previous day', scroll=False)
    # Every exercise is alone in its movement here, so all are primary until one is switched
    role = f"SELECT DISTINCT sessionRole,roleFrom FROM SetEntry WHERE exercise='{BENCH}' AND date=(SELECT max(date) FROM SetEntry)"
    expect(sql(role) == 'PRIMARY|AUTO', 'the first lift of a movement starts as primary')
    tap('Primary', scroll=False)
    expect(sql(role) == 'SECONDARY|YOU', 'one tap makes it secondary')
    shot('03e_roles')
    tap('Secondary', scroll=False)
    expect(sql(role) == 'PRIMARY|YOU', 'another tap makes it primary again')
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
    expect(shows('Active day starts') and shows('7:00 am') and shows('Smart Pace Warnings'), 'the active day can be set')
    shot('08_pace_settings')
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
    tap('Show Cardio Tracking')
    shot('12_cardio_on')
    back()
    up()
    tap('Steps')
    expect(shows('Recent activities'), 'activities show once turned on')
    shot('13_activities')
    alive('settings')


def widgets():
    launch()
    up()
    tap('Settings')
    tap('Add 4-in-1 widget')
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


if __name__ == '__main__':
    boot()
    print(adb('install', sys.argv[1]))
    launch()
    if sys.argv[2:] != ['setup']:
        skip_setup()
    # Split up, so each part is done within a quarter of an hour
    parts = {'app': (seed, dashboard, strength, history, profile, settings, widgets, reminder),
             'food': (seed, check_food.diary, check_food.waste, check_food.over, check_food.repair),
             'meals': (seed, check_food.diary, check_food.drafts, check_food.references, check_food.again),
             'data': (seed, check_food.diary, check_food.scanner, check_food.sharing, check_food.imports),
             'setup': (check_setup.guide,)}
    for part in parts[sys.argv[2]] if len(sys.argv) > 2 else dict.fromkeys(sum((parts[p] for p in ('app', 'food', 'meals', 'data')), ())):
        try:
            part()
        except Exception:
            traceback.print_exc()
            fail(f'{part.__name__} stopped early')
    crashes = adb('logcat', '-d', '-s', 'AndroidRuntime:E')
    if PKG in crashes:
        fail('crash:\n' + crashes[-3000:])
    print('\nPROBLEMS:' if problems else '\nEverything passed.', *problems, sep='\n- ')
    sys.exit(1 if problems else 0)
