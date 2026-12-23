"""The food diary, meals waiting for an estimate, writing to Health Connect, and importing files."""
import csv, io, json, time, zipfile
from phone import *

ANSWER = {'meal': 'Dinner', 'assumptions': 'Braised pork, fat trimmed.', 'items': [
    {'name': 'Pork Adobo', 'category': 'meat', 'grams': 120, 'calories': 282, 'protein': 30, 'carbs': 2, 'fat': 17, 'confidence': 'high'},
    {'name': 'Bok Choy', 'category': 'veg', 'grams': 80, 'calories': 14, 'protein': 1.2, 'carbs': 2, 'fat': 0.2, 'confidence': 'medium'}]}


def today():
    return sh('date +%F').strip()


def open_diary():
    fresh()
    tap('Nutrition')
    tap('Open Food Diary')
    time.sleep(1)


def create(name, numbers):
    """Creates a food per 100 g, which opens its logging sheet."""
    tap('My Foods', scroll=False)
    tap('Create a Food')
    fill_in('Name', name)
    for label, n in zip(('Calories', 'Protein (g)', 'Carbs (g)', 'Fat (g)'), numbers):
        fill_in(label, n)
    tap('Save', scroll=False)
    time.sleep(1)


def diary():
    open_diary()
    shot('20_diary')
    tap('Add Food')
    time.sleep(1)
    shot('21_add_food')
    expect(all(find(x) for x in ('All', 'Recent', 'My Foods', 'Recipes')), 'Add Food has its four tabs')
    create('Garlic Rice', ('160', '3', '30', '3'))
    shot('22_log_sheet')
    fill(0, '2.5')
    back()
    expect(shows('400', False), 'the preview follows the amount')
    tap('Add', scroll=False)
    time.sleep(1)
    expect(sql('SELECT date,meal,amountText,kcal,run FROM FoodLogEntry') == f'{today()}|Breakfast|250 g|400.0|0', 'a food is logged with its amount')
    back()
    expect(shows('FitDash', False) and shows('250 g', False), 'the diary counts it from FitDash')
    shot('23_diary_logged')
    # The answer an AI app gives, fenced and with the wrong meal in it
    tap('Paste AI Log')
    fill_in('Cooked Meat (g)', '150')
    tap('Copy Prompt')
    tap('Paste from Clipboard')
    time.sleep(1)
    shot('24_paste_error')
    # The prompt itself was on the clipboard, and its empty form isn't an answer
    expect(shows('the prompt itself') and shows('Raw Clipboard') and shows('Copy Repair Prompt'), 'the prompt was copied, and an unusable answer is explained')
    tap('Raw Clipboard', exact=False)
    shot('24b_raw_clipboard')
    tap('Close', scroll=False)
    fresh()
    tap('Nutrition')
    tap('Open Food Diary')
    tap('Paste AI Log')
    fill_in('Cooked Meat (g)', '150')
    shows('Paste AI Response')
    type_in('Paste AI Response', '```json ' + json.dumps(ANSWER, separators=(',', ':')) + ' ```')
    tap('Review', scroll=False)
    time.sleep(1)
    shot('25_review')
    expect(shows('Braised pork', False) and shows('367 kcal', False), 'the weighed 150 g scales the estimate, and assumptions are shown')
    tap('Save as Recipe')
    tap('Log to Dinner', scroll=False)
    time.sleep(1.5)
    expect(sql("SELECT meal,source,name,amountText,kcal FROM FoodLogEntry WHERE source='PASTE' ORDER BY id") == 'Dinner|PASTE|Pork Adobo|150 g|352.5\nDinner|PASTE|Bok Choy|80 g|14.0', 'the reviewed meal is logged')
    expect(sql('SELECT name FROM SavedRecipe') == 'Pork Adobo and Bok Choy', 'and saved as a recipe')
    alive('the diary')


def repair():
    """An answer that stops partway, which only Sanitize & Retry takes."""
    open_diary()
    tap('Paste AI Log')
    text = json.dumps(ANSWER, separators=(',', ':'))
    shows('Paste AI Response')
    type_in('Paste AI Response', text[:text.index('Bok') + 20])
    tap('Review', scroll=False)
    time.sleep(1)
    up()
    expect(shows('stops partway'), 'a cut-off answer is explained')
    shot('25b_stopped')
    tap('Sanitize & Retry')
    time.sleep(1.5)
    shot('25c_repaired')
    expect(shows('Pork Adobo') and shows('stopped partway') and not find('Bok Choy'), 'the finished foods are kept, and the review says some are missing')
    alive('repairing')


def scanner():
    sh(f'pm revoke {PKG} android.permission.CAMERA')
    open_diary()
    tap('Add Food')
    tap('Scan barcode')
    time.sleep(2)
    shot('21b_camera_question')
    refuse = find('t allow', False)
    if refuse:
        touch(refuse[2], refuse[3])
    time.sleep(3)
    expect(shows('FitDash needs the camera', False) and find('Allow Camera'), 'saying no is explained, with a button to change it')
    tap('Allow Camera')
    time.sleep(1.5)
    refuse = find('t allow', False)
    if refuse:
        touch(refuse[2], refuse[3])
    time.sleep(1)
    expect(find('Open App Settings'), 'saying no twice leads to the settings')
    shot('21c_blocked')
    # The number can be typed all the same
    fill_in('Manual Barcode', '3017624010702')
    tap('Look Up', scroll=False)
    expect(shows("don't add up", False), 'a typo is caught by the check digit')
    fill_in('Manual Barcode', '3017624010701')
    tap('Look Up', scroll=False)
    time.sleep(8)
    shot('21d_found')
    expect(shows('Nutella', False), 'a typed barcode finds the product')
    tap('Add', scroll=False)
    time.sleep(1)
    sh(f'pm grant {PKG} android.permission.CAMERA')
    open_diary()
    tap('Add Food')
    tap('Scan barcode')
    time.sleep(5)
    shot('21e_camera')
    expect(shows('Hold the barcode', False) and not find('Try Again'), 'the camera runs')
    # Now from this phone alone
    sh('svc wifi disable; svc data disable')
    time.sleep(3)
    fill_in('Manual Barcode', '3017624010701')
    tap('Look Up', scroll=False)
    time.sleep(3)
    expect(shows('Nutella', False), 'a product logged before is found offline')
    tap('Cancel', scroll=False)
    tap('Scan barcode')
    time.sleep(2)
    fill_in('Manual Barcode', '96385074')
    tap('Look Up', scroll=False)
    time.sleep(12)
    shot('21f_offline')
    expect(shows('reach the food databases', False) and find('Try Again'), 'being offline is explained')
    sh('svc wifi enable; svc data enable')
    time.sleep(8)
    tap('Try Again', scroll=False)
    time.sleep(12)
    shot('21g_missing')
    expect(shows('No product found', False) or shows('kcal', False), 'trying again asks once more')
    sql("SELECT 1")
    alive('the scanner')


def drafts():
    before = sql('SELECT count(*),sum(kcal) FROM FoodLogEntry')
    open_diary()
    tap('Scan Meal')
    time.sleep(1)
    shot('26_scan')
    fill_in('Cooked Meat (g)', '200')
    fill_in('Optional Note', 'pork adobo with bok choy')
    shot('26b_scan_filled')
    tap('Save as Draft (Estimate Later)', scroll=False)
    time.sleep(1.5)
    meal = sql('SELECT meal FROM MealDraft')
    expect(sql('SELECT status,date,meatGrams,note FROM MealDraft') == f'PENDING|{today()}|200.0|pork adobo with bok choy', 'a draft is saved as pending')
    expect(sql('SELECT count(*),sum(kcal) FROM FoodLogEntry') == before, 'a draft adds nothing to the day')
    expect(shows('Pending Queue', False) and shows("isn't counted yet", False), 'the diary says one is waiting')
    shot('27_diary_pending')
    expect(shows('Pending AI'), 'the draft is marked in its meal')
    shot('27b_pending_row')
    up()
    tap('Pending Queue')
    time.sleep(1)
    shot('28_queue')
    tap(f'Today, {meal}')
    time.sleep(1)
    shot('29_draft')
    expect(shows('no key needed', False) and shows('Estimate with AI'), 'both ways are there')
    up()
    shows('Paste AI Response')
    type_in('Paste AI Response', json.dumps(ANSWER, separators=(',', ':')))
    tap('Review')
    time.sleep(1.5)
    shot('30_draft_review')
    expect(sql('SELECT status FROM MealDraft') == 'PARSED' and sql('SELECT count(*),sum(kcal) FROM FoodLogEntry') == before, 'an estimate makes it parsed, still without counting')
    expect(find(f'Confirm & Log to {meal}'), "it keeps its own meal, whatever the answer says")
    tap(f'Confirm & Log to {meal}', scroll=False)
    time.sleep(2)
    expect(sql('SELECT status,photo FROM MealDraft') == 'LOGGED|', 'confirming logs it')
    expect(sql(f"SELECT date,meal,kcal FROM FoodLogEntry WHERE name='Pork Adobo' ORDER BY id DESC LIMIT 1") == f'{today()}|{meal}|470.0', 'with the weight from the scale')
    expect(not find('Pending Queue'), 'the queue is empty again')
    # Another one, thrown away
    tap('Scan Meal')
    fill_in('Optional Note', 'coffee')
    tap('Save as Draft (Estimate Later)', scroll=False)
    time.sleep(1)
    tap('Pending Queue')
    tap(f'Today, {meal}')
    tap('Discard Draft')
    tap_last('Discard Draft')
    time.sleep(1.5)
    expect(sql("SELECT count(*) FROM MealDraft WHERE status!='LOGGED'") == '0', 'a discarded draft is gone')
    alive('drafts')


def references():
    """A meal measured against a hand and a bank card, because there was no scale."""
    fresh()
    tap('Settings')
    fill_in_below('Palm', '9 cm wide')
    shot('30a_portion_settings')
    open_diary()
    tap('Scan Meal')
    tap('Hand / Object')
    tap('Bank card')
    shot('30b_reference_fields')
    expect(shows('palm: 9 cm wide', False) and shows('85.6 × 54 mm', False), 'the hand from Settings and the card are used')
    fill_in('Meat, such as 1 palm', '1.5 palms')
    tap('Save as Draft (Estimate Later)', scroll=False)
    time.sleep(1.5)
    saved = sql('SELECT basis,meatGrams,reference FROM MealDraft ORDER BY id DESC LIMIT 1')
    expect(saved.startswith('REFERENCE_ESTIMATE||') and '1.5 palms' in saved and '"kind":"CARD"' in saved, f'the draft keeps its reference: {saved}')
    tap('Pending Queue')
    expect(shows('Ref Est.', False), 'the queue marks it')
    shot('30c_reference_draft')
    tap('Today, ', exact=False)
    shows('Paste AI Response')
    type_in('Paste AI Response', json.dumps(ANSWER, separators=(',', ':')))
    tap('Review')
    time.sleep(1.5)
    expect(shows('Estimate (no scale)', False) and not find('High confidence'), 'the review warns, and nothing is called certain')
    shot('30d_reference_review')
    tap('Confirm & Log to', exact=False, scroll=False)
    time.sleep(2)
    expect(sql('SELECT name,basis,confidence FROM FoodLogEntry ORDER BY id DESC LIMIT 2') == 'Bok Choy|REFERENCE_ESTIMATE|Medium\nPork Adobo|REFERENCE_ESTIMATE|Medium', 'the diary keeps how it was measured')
    expect(shows('Ref Est.') and shows('Medium confidence'), 'and shows it')
    shot('30e_reference_diary')
    alive('references')


def store(query):
    """Asks Health Connect's own database what it holds."""
    path = sh('ls /data/system_ce/0/healthconnect/healthconnect.db /data/misc_ce/0/apexdata/com.android.healthfitness/healthconnect.db 2>/dev/null').split()
    return sh(f'sqlite3 {path[0]} "{query}"').strip() if path else 'no database'


def waste():
    """Takes the bones off something that was logged, and puts them back."""
    open_diary()
    before = sql("SELECT round(kcal, 1), grams FROM FoodLogEntry WHERE name='Pork Adobo' ORDER BY id LIMIT 1").split('|')
    expect(before == ['352.5', '150.0'], f'the adobo is there to adjust: {before}')
    tap('Pork Adobo')
    tap('Adjust Leftovers / Bones')
    fill_in('Waste / Bones (g)', '50')
    tap('Bones')
    expect(shows('150 g − 50 g bones = 100 g eaten') and shows('235 kcal, P 25 g', False), 'the preview shows what was eaten')
    shot('39_waste')
    tap('Save Adjustment')
    time.sleep(1.5)
    expect(shows('−50 g waste'), 'the diary marks it')
    shot('39b_waste_diary')
    row = "SELECT round(kcal, 1), originalGrams, wasteGrams, wasteNote FROM FoodLogEntry WHERE name='Pork Adobo' ORDER BY id LIMIT 1"
    expect(sql(row) == '352.5|150.0|50.0|Bones', f'the entry keeps what was logged: {sql(row)}')
    fresh()
    tap('Nutrition')
    expect(shows('649', False), 'the dashboard counts what was eaten')
    open_diary()
    tap('Pork Adobo')
    tap('Adjust Leftovers / Bones')
    tap('Reset to 0')
    tap('Save Adjustment')
    time.sleep(1.5)
    expect(sql(row) == '352.5|150.0|0.0|' and not find('−50 g waste'), f'undoing brings it all back: {sql(row)}')
    alive('adjusting waste')


FOODS = "SELECT count(*) FROM nutrition_record_table WHERE client_record_id LIKE 'fitdash-food-%'"
LIFTS = "SELECT client_record_id,title FROM exercise_session_record_table WHERE client_record_id LIKE 'fitdash-workout-%'"


def sharing():
    sh(f'pm grant {PKG} android.permission.health.WRITE_NUTRITION; pm grant {PKG} android.permission.health.WRITE_EXERCISE')
    fresh()
    time.sleep(8)
    count = sql('SELECT count(*) FROM FoodLogEntry WHERE run=0')
    expect(store(FOODS) == count, f'all {count} foods are in Health Connect, found {store(FOODS)}')
    # A set logged now has a time, and finishing sends the workout right away
    fresh()
    open_log()
    tap('Add exercise')
    tap('Chest')
    tap('Flat Barbell Bench Press')
    time.sleep(1)
    fill(0, '155')
    fill(1, '5')
    back()
    tap('Save', scroll=False)
    time.sleep(1)
    expect(sql(f"SELECT count(*) FROM SetEntry WHERE date='{today()}' AND at IS NOT NULL") == '1', 'a set keeps the time it was logged')
    tap('Back to workout', scroll=False)
    time.sleep(1)
    tap('Finish Workout')
    tap('Not rated')
    tap('8, 2 more reps in you')
    shot('31_finish')
    tap('Save', scroll=False)
    time.sleep(3)
    expect(store(LIFTS) == f'fitdash-workout-{today()}|Chest', f'the finished workout is in Health Connect: {store(LIFTS)}')
    shot('32_finished')
    fresh()
    tap('Settings')
    expect(shows('Up to date'), 'the settings say it is up to date')
    shot('33_sync_settings')
    tap('Sync Now')
    time.sleep(3)
    expect(store(FOODS) == count and len(store(LIFTS).splitlines()) == 1, 'syncing again adds no copies')
    # An edit replaces, and a deletion removes
    open_diary()
    tap('Garlic Rice')
    fill(0, '3')
    back()
    tap('Save', scroll=False)
    time.sleep(5)
    energy = store("SELECT count(*),max(energy) FROM nutrition_record_table WHERE meal_name='Garlic Rice'")
    expect(energy.startswith('1|') and '480' in energy, f'an edited food is replaced, not added: {energy}')
    # Leftovers go the same way: smaller numbers in the same record
    tap('Garlic Rice')
    tap('Adjust Leftovers / Bones')
    if find('Weight as served (g)'):
        fill_in('Weight as served (g)', '300')
    fill_in('Waste / Bones (g)', '100')
    tap('Save Adjustment')
    time.sleep(5)
    left = store("SELECT count(*),max(energy) FROM nutrition_record_table WHERE meal_name='Garlic Rice'")
    row = sql("SELECT kcal,originalGrams,wasteGrams FROM FoodLogEntry WHERE name='Garlic Rice'").split('|')
    expect(left.startswith('1|') and abs(float(left.split('|')[1]) / 1000 - float(row[0]) * (float(row[1]) - 100) / float(row[1])) < 0.1, f'what was left over comes off the same record: {left} {row}')
    tap('Garlic Rice')
    tap('Delete', scroll=False)
    time.sleep(5)
    expect(store(FOODS) == str(int(count) - 1), 'a deleted food is taken out again')
    alive('sharing')


NUTRITION = [['Date', 'Meal', 'Calories', 'Fat (g)', 'Saturated Fat', 'Sodium (mg)', 'Carbohydrates (g)', 'Fiber', 'Protein (g)', 'Note'],
             ['2026-11-01', 'Breakfast', '412.5', '14.2', '3', '540', '38', '4', '31.4', ''], ['2026-11-01', 'Lunch', '1,020', '40', '9', '1800', '96', '8', '62', 'rice, extra'], ['2026-11-02', 'Dinner', '0', '0', '0', '0', '0', '0', '0', '']]
EXERCISE = [['Date', 'Exercise', 'Type', 'Exercise Calories', 'Exercise Minutes', 'Sets', 'Reps Per Set', 'Pounds', 'Steps', 'Note'],
            ['2026-11-01', 'Running (jogging), 5 mph', 'Cardio', '310', '32', '', '', '', '', ''], ['2026-11-02', 'Lat Pulldown', 'Strength', '', '', '3', '10', '120', '', '']]
WEIGHT = [['Date', 'Body Fat %', 'Weight'], ['2026-11-01', '24.5', '171.2'], ['2026-11-02', '', '170.6']]


def choose(name):
    tap('Choose Files')
    time.sleep(2.5)
    if not find(name):
        # The file picker opens on recent files, which don't list ones copied over adb
        tap('Show roots', scroll=False)
        tap_last('Downloads')
        time.sleep(1.5)
    shot('34_file_picker')
    tap(name)
    time.sleep(3)


def imports():
    with zipfile.ZipFile('mfp.zip', 'w') as z:
        for name, rows in (('Nutrition-Summary.csv', NUTRITION), ('Exercise-Summary.csv', EXERCISE), ('Measurement-Summary.csv', WEIGHT)):
            text = io.StringIO()
            csv.writer(text).writerows(rows)
            z.writestr(name, text.getvalue())
    adb('push', 'mfp.zip', '/sdcard/Download/mfp.zip')
    sh('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/mfp.zip')
    sets = sql('SELECT count(*) FROM SetEntry')
    fresh()
    tap('Settings')
    tap('Import Data')
    time.sleep(1)
    shot('35_import')
    choose('mfp.zip')
    expect(shows('Import 2 foods'), 'the preview counts the foods')
    shot('36_import_food')
    expect(sql('SELECT count(*) FROM FoodLogEntry WHERE run>0') == '0', 'nothing is saved before Import')
    for button in ('Import 2 foods', 'Import 3 sets and 1 activity', 'Import 2 weigh-ins'):
        tap(button)
        time.sleep(1.5)
    shot('37_imported')
    expect(sql('SELECT date,meal,kcal,source FROM FoodLogEntry WHERE run>0') == '2026-11-01|Breakfast|412.5|IMPORT\n2026-11-01|Lunch|1020.0|IMPORT', 'the foods are in the diary')
    expect(sql('SELECT count(*) FROM SetEntry') == str(int(sets) + 3) and sql('SELECT name,minutes FROM PastActivity') == 'Running (jogging), 5 mph|32', 'sets and activities are kept apart')
    expect(sql("SELECT date,weight,fat FROM BodyEntry WHERE source='Imported'") == '2026-11-01|171.2|24.5\n2026-11-02|170.6|', 'the weigh-ins are saved')
    up()
    choose('mfp.zip')
    expect(shows('Nothing New to Import'), 'the same file adds nothing the second time')
    time.sleep(3)
    expect(store("SELECT count(*) FROM nutrition_record_table WHERE meal_name LIKE '%all foods'") == '0', 'imported food is not written to Health Connect')
    for _ in range(3):
        shows('Past Imports')
        sh('input swipe 540 1700 540 700 250')
        time.sleep(1)
        tap('Undo')
        tap('Undo Import', scroll=False)
        time.sleep(1.5)
    shot('38_undone')
    left = sql("SELECT (SELECT count(*) FROM FoodLogEntry WHERE run>0),(SELECT count(*) FROM PastActivity),(SELECT count(*) FROM BodyEntry WHERE source='Imported'),(SELECT count(*) FROM SetEntry),(SELECT count(*) FROM ImportRun)")
    expect(left == f'0|0|0|{sets}|0', f'undoing takes everything out again: {left}')
    alive('imports')
