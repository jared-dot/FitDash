"""The food diary, meals waiting for an estimate, writing to Health Connect, and importing files."""
import csv, datetime, http.server, io, json, threading, time, zipfile
import label
from phone import *

ANSWER = {'meal': 'Dinner', 'assumptions': 'Braised pork, fat trimmed.', 'items': [
    {'name': 'Pork Adobo', 'category': 'meat', 'grams': 120, 'calories': 282, 'protein': 30, 'carbs': 2, 'fat': 17, 'confidence': 'high'},
    {'name': 'Bok Choy', 'category': 'veg', 'grams': 80, 'calories': 14, 'protein': 1.2, 'carbs': 2, 'fat': 0.2, 'confidence': 'medium'}]}


def today(days=0):
    return str(datetime.date.fromisoformat(sh('date +%F').strip()) + datetime.timedelta(days=days))


def open_diary():
    fresh()
    card('Nutrition')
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
    expect(shows('250 g') and not find('Sample data'), 'the diary counts it, and not what Health Connect says')
    shot('23_diary_logged')
    # The answer an AI app gives, fenced and with the wrong meal in it
    paste_log()
    fill_in('Cooked Meat (g)', '150')
    tap('Copy Prompt')
    # Android shows what was copied in a little window of its own over the bottom of the screen, and a tap there would be for that
    time.sleep(8)
    tap('Paste from Clipboard')
    time.sleep(1)
    shot('24_paste_error', log=True)
    # The prompt itself was on the clipboard, and its empty form isn't an answer
    expect(shows('the prompt itself') and shows('Raw Clipboard') and shows('Copy Repair Prompt'), 'the prompt was copied, and an unusable answer is explained')
    tap('Raw Clipboard', exact=False)
    shot('24b_raw_clipboard')
    tap('Close', scroll=False)
    fresh()
    card('Nutrition')
    tap('Open Food Diary')
    paste_log()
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


def paste_log():
    """From the menu at the top of the diary."""
    up()
    tap('More', scroll=False)
    tap('Paste AI Log', scroll=False)
    time.sleep(0.6)


def repair():
    """An answer that stops partway, which only Sanitize & Retry takes."""
    open_diary()
    paste_log()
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
    expect(shows('No product found', False) or shows('Only the name was found', False) or shows('kcal', False), 'trying again asks once more')
    sql("SELECT 1")
    alive('the scanner')


def in_gallery(name):
    """A pushed file only counts as a photo once Android has looked at it."""
    path = f'/storage/emulated/0/Pictures/{name}'
    for _ in range(5):
        print('SCAN', sh(f'content call --uri content://media --method scan_file --arg {path}; am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://{path}')[:300])
        time.sleep(3)
        if name in sh('content query --uri content://media/external/images/media --projection _data'):
            return
    fail(f'{name} is not in the gallery')


def pick_newest():
    """Takes the newest photo in Android's picker, which can open before it knows about a new one."""
    for _ in range(4):
        tap('Choose a Photo', scroll=False)
        time.sleep(4)
        photo = find('Photo taken', False) or find('Media item', False)
        if photo:
            touch(photo[2], photo[3])
            return True
        print('PICKER', texts()[:20])
        # It has to be gone, because it would lie on top of the app from here on
        back()
        time.sleep(4)
    shot('62_picker', log=True)
    fail('no photo to pick')
    return False


def labels():
    """A Canadian label from the gallery, read on the phone alone, becomes a food with its numbers."""
    sh('svc wifi disable; svc data disable')
    for name, rows in (('canadian', label.CANADIAN), ('american', label.AMERICAN)):
        label.draw(rows, f'{name}.png', 2)
        adb('push', f'{name}.png', f'/sdcard/Pictures/{name}.png')
        in_gallery(f'{name}.png')
        open_diary()
        tap('Add Food')
        tap('Scan nutrition label')
        time.sleep(3)
        allow = find('While using the app', False) or find('Only this time', False)
        if allow:
            touch(allow[2], allow[3])
            time.sleep(4)
        shot(f'62_{name}_scanner')
        if not pick_newest():
            continue
        # Reading it takes this emulator a few seconds
        for _ in range(12):
            time.sleep(2)
            if find('Review & Save Food'):
                break
        shot(f'63_{name}_review', log=True)
        expect(find('Review & Save Food'), 'the photo leads to the review')
        fields = [x[0] for x in nodes() if 'EditText' in x[4]]
        want = ['1 cup', '240', '210', '9', '27', '8'] if name == 'canadian' else ['2/3 cup', '55', '230', '3', '37', '8']
        expect(all(w in fields for w in want), f'every number is read: {fields}')
        fill_in('Name', f'Label {name}')
        tap('Save', scroll=False)
        time.sleep(1.5)
        expect(sql(f"SELECT round(kcal*servingGrams/100),servingText,ml,mine FROM FoodItem WHERE name='Label {name}'") == ('210.0|1 cup|1|1' if name == 'canadian' else '230.0|2/3 cup|0|1'), 'and saved to My Foods')
        tap('Add', scroll=False)
        time.sleep(1.5)
        expect(sql(f"SELECT round(kcal) FROM FoodLogEntry WHERE name='Label {name}'") == ('210.0' if name == 'canadian' else '230.0'), 'and logged right away')
    sh('svc wifi enable; svc data enable')
    time.sleep(8)
    alive('scanning labels')


def usda():
    """USDA without a key. Build machines share their addresses, so the shared key may well be used up there, and then the app has to say so."""
    open_diary()
    tap('Add Food')
    type_in('Search for a food', 'cheddar cheese')
    time.sleep(12)
    # The keyboard covers half the list, and takes the swipes meant for it
    if 'mInputShown=true' in sh('dumpsys input_method'):
        back()
    shot('64_search', log=True)
    seen = ' | '.join(texts())
    print('SEARCH', seen[:900])
    expect('USDA: Done' in seen or 'demo key' in seen or 'USDA couldn' in seen or 'USDA took' in seen or shows('USDA: ') or find('USDA', False), 'USDA answers, or the app says why not')
    alive('searching')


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
    expect(shows("isn't counted yet") and shows('Pending Queue'), 'the diary says one is waiting')
    shot('27_diary_pending')
    expect(shows('Pending AI'), 'the draft is marked in its meal')
    shot('27b_pending_row')
    up()
    tap('Pending Queue')
    time.sleep(1)
    shot('28_queue')
    # As if it was yesterday's meal
    back()
    sql(f"UPDATE MealDraft SET date='{today(-1)}'")
    fresh()
    open_diary()
    expect(not shows('Pending Queue', False) and not find('Pending AI'), "today says nothing about yesterday's meal")
    up()
    expect(find('Meals are waiting there'), 'only the arrow has a dot')
    shot('28b_other_day', log=True)
    tap('Previous day', scroll=False)
    time.sleep(1)
    expect(shows('Pending Queue'), "it's in yesterday's queue")
    sql(f"UPDATE MealDraft SET date='{today()}'")
    fresh()
    open_diary()
    tap('Pending Queue')
    time.sleep(1)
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
    settings_page('Portion References')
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
    tap('Meat: ', exact=False)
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
    # The scale turned up after all
    kept = sql("SELECT id FROM FoodLogEntry WHERE basis='REFERENCE_ESTIMATE' AND name='Pork Adobo'")
    calories = float(sql(f'SELECT kcal/grams FROM FoodLogEntry WHERE id={kept}'))
    hits = [x for x in nodes() if x[0] == 'Pork Adobo']
    touch(hits[-1][2], hits[-1][3])
    fill(0, '180')
    back()
    expect(shows('Weighed on a scale') and shows('Was '), 'typing in grams says it was weighed, and shows the old numbers')
    shot('30f_update_weight')
    tap('Save', scroll=False)
    time.sleep(1.5)
    row = sql(f'SELECT basis,originalGrams,kcal FROM FoodLogEntry WHERE id={kept}').split('|')
    expect(row[:2] == ['SCALE_GRAMS', '180.0'] and abs(float(row[2]) - calories * 180) < 0.1, f'the badge changes and the numbers follow: {row}')
    alive('references')


def again():
    """A second estimate for something that's already in the diary."""
    open_diary()
    rows = "SELECT group_concat(id || ':' || at || ':' || date) FROM (SELECT * FROM FoodLogEntry ORDER BY id)"
    before = sql(rows)
    expect(shows('Scale'), 'a weighed food says so')
    tap('Pork Adobo')
    tap('Re-estimate (AI / Paste)')
    time.sleep(1)
    expect(shows('In your diary now', False) and shows('Copy Prompt'), 'the entry opens for another estimate')
    up()
    fill_in_below('Weight as served (g), if you know it', '200')
    shot('39e_reestimate')
    shows('Paste AI Response')
    type_in('Paste AI Response', json.dumps({'assumptions': '', 'items': [{'name': 'Adobo', 'category': 'meat', 'grams': 100, 'calories': 210, 'protein': 24, 'carbs': 2, 'fat': 12, 'confidence': 'high', 'assumptions': 'Lean'}]}, separators=(',', ':')))
    tap('Review')
    time.sleep(1.5)
    expect(shows('Review Estimate') and shows('420 kcal', False), 'the answer is scaled to the new weight')
    shot('39f_reestimate_review')
    tap('Update', scroll=False)
    time.sleep(1.5)
    new = sql("SELECT name,source,basis,originalGrams FROM FoodLogEntry WHERE round(kcal)=420")
    expect(new == 'Pork Adobo|PASTE|SCALE_GRAMS|200.0' and sql(rows) == before, f'the row has the new numbers, and nothing was added: {new}')
    shot('39g_reestimated')
    alive('estimating again')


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
    fill_in('Left on the plate (g)', '50')
    tap('Bones / Skin / Shells')
    expect(shows('150 g − 50 g bones = 100 g eaten') and shows('235 kcal, P 25 g'), 'the preview shows what was eaten')
    shot('39_waste', log=True)
    # Not when the estimate had them off already
    tap('The calories already leave the bones out')
    expect(shows('353 kcal, P 38 g', False) or shows('352 kcal, P 38 g', False), 'bones that are left out already don\'t come off twice')
    tap('The calories already leave the bones out')
    expect(shows('235 kcal, P 25 g'), 'and they do when they were counted')
    tap('Save Adjustment')
    time.sleep(1.5)
    expect(shows('−50 g bones'), 'the diary marks it')
    shot('39b_waste_diary')
    row = "SELECT round(kcal, 1), originalGrams, wasteGrams, wasteKind FROM FoodLogEntry WHERE name='Pork Adobo' ORDER BY id LIMIT 1"
    expect(sql(row) == '352.5|150.0|50.0|BONES', f'the entry keeps what was logged: {sql(row)}')
    fresh()
    card('Nutrition')
    expect(shows('649', False), 'the dashboard counts what was eaten')
    open_diary()
    tap('Pork Adobo')
    tap('Adjust Leftovers / Bones')
    tap('Reset to 0')
    tap('Save Adjustment')
    time.sleep(1.5)
    expect(sql(row) == '352.5|150.0|0.0|' and not find('−50 g bones'), f'undoing brings it all back: {sql(row)}')
    alive('adjusting waste')


def hold(text):
    row = find(text)
    sh(f'input swipe {row[2]} {row[3]} {row[2]} {row[3]} 1100')
    time.sleep(1)


def quick():
    """Quick Add, and holding a food to take it out of the diary or off the Recent list."""
    open_diary()
    up()
    before = sql('SELECT count(*) FROM FoodLogEntry')
    tap('Quick Add')
    fill_in('Protein (g)', '30')
    fill_in('Carbs (g)', '40')
    expect(shows('Your macros come to 280 kcal.'), 'the calories follow from the macros')
    fill_in('Calories', '450')
    shot('28a_quick_add')
    tap('Add', scroll=False)
    time.sleep(1)
    expect(sql("SELECT kcal,protein,carbs,fat FROM FoodLogEntry WHERE amountText='Quick Add'") == '450.0|30.0|40.0|0.0', 'numbers alone can be logged')
    expect(shows('P 30 g, C 40 g'), 'and show in the diary')
    shot('28b_quick_logged')
    tap('P 30 g, C 40 g')
    expect(find('Edit Quick Add'), 'a tap opens the same numbers')
    fill_in('Calories', '500')
    tap('Save', scroll=False)
    time.sleep(1)
    expect(sql("SELECT kcal FROM FoodLogEntry WHERE amountText='Quick Add'") == '500.0', 'they can be changed')
    shows('P 30 g, C 40 g')
    hold('P 30 g, C 40 g')
    expect(find('1 selected'), 'holding it selects it')
    tap('Delete selected', scroll=False)
    expect(find('Delete Quick Add?'), 'and deleting asks first')
    tap('Delete', scroll=False)
    time.sleep(1)
    expect(sql('SELECT count(*) FROM FoodLogEntry') == before, 'and it is gone')
    up()
    tap('Add Food')
    tap('Recent', scroll=False)
    time.sleep(1)
    name = sql('SELECT name FROM FoodItem WHERE lastUsed>0 ORDER BY lastUsed DESC LIMIT 1')
    hold(name)
    shot('28c_hold')
    expect(find(f'Remove {name} from Recent?'), 'holding a recent food offers to remove it')
    tap('Remove', scroll=False)
    time.sleep(1)
    expect(not find(name), 'it leaves the list')
    expect(sql('SELECT count(*) FROM FoodLogEntry') == before, 'and the diary keeps what was logged')
    alive('quick add')


def over():
    """Smaller goals than what's been eaten, so every bar runs over."""
    fresh()
    settings_page('Calories & Macros')
    fill_setting('Daily calories', '600')
    fill_setting('Protein (g)', '30')
    fresh()
    card('Nutrition')
    time.sleep(1)
    expect(shows('+16 g over') and shows('Over by'), f'the dashboard says how far over: {texts()}')
    shot('39c_over_dashboard')
    open_diary()
    expect(find('167') and find('over') and not find('-167', False), f'the diary says over instead of left: {texts()}')
    expect(find('+16 g over'), 'and so does a macro')
    shot('39d_over_diary')
    fresh()
    settings_page('Calories & Macros')
    fill_setting('Daily calories', '1700')
    fill_setting('Protein (g)', '')
    alive('over the goal')


FOODS = "SELECT count(*) FROM nutrition_record_table WHERE client_record_id LIKE 'fitdash-food-%'"
LIFTS = "SELECT client_record_id,title FROM exercise_session_record_table WHERE client_record_id LIKE 'fitdash-workout-%'"


def sharing():
    sh(f'pm grant {PKG} android.permission.health.WRITE_NUTRITION; pm grant {PKG} android.permission.health.WRITE_EXERCISE')
    fresh()
    time.sleep(8)
    count = sql('SELECT count(*) FROM FoodLogEntry WHERE run=0')
    expect(store(FOODS) == count, f'all {count} foods are in Health Connect, found {store(FOODS)}')
    # A set logged now has a time, and finishing sends the workout right away
    # The set starts the rest timer, which would ask about notifications. The timer check in check.py answers that question.
    sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
    fresh()
    open_log()
    tap('Add exercise')
    tap('Exercises for Chest', scroll=False)
    time.sleep(1.5)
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
    time.sleep(1)
    tap('Tap to rate how hard it was')
    time.sleep(0.8)
    expect(shows('Gave it everything', False) and shows('Light, could have kept going'), 'every step of the effort scale is explained')
    shot('32c_effort', log=True)
    tap('2 more reps were possible')
    shot('31_finish')
    tap('Save', scroll=False)
    time.sleep(3)
    expect(store(LIFTS) == f'fitdash-workout-{today()}|Chest', f'the finished workout is in Health Connect: {store(LIFTS)}')
    shot('32_finished')
    fresh()
    settings_page('Health Connect')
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
    fill_in('Left on the plate (g)', '100')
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
    settings_page('Backup & Sync')
    tap('Import From Another App')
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


class SlowAi(http.server.BaseHTTPRequestHandler):
    """Speaks Chat Completions like Ollama, and takes its time. The app only sees an address you could type in Settings."""
    wait, asked, photos, most = 8, [], [], 99

    def do_POST(self):
        prompt = self.rfile.read(int(self.headers['Content-Length'])).decode()
        self.asked.append(prompt)
        self.photos.append(prompt.count('"type":"image_url"'))
        if self.photos[-1] > self.most:
            body = b'{"error":{"message":"At most 1 image(s) may be provided in one request."}}'
            self.send_response(400)
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        time.sleep(self.wait)
        ate = 'After I ate' in prompt
        wontons = {'assumptions': 'Crab and cream cheese, deep fried.', 'items': [{'name': 'Fried Crab and Cheese Wonton', 'category': 'other', 'unitLabel': 'pc', 'estimatedCount': 12, 'gramsPerUnit': 18, 'caloriesPerUnit': 52,
            'proteinPerUnit': 2, 'carbsPerUnit': 5, 'fatPerUnit': 2.7, 'grams': 216, 'inedible': 0, 'calories': 624, 'protein': 24, 'carbs': 60, 'fat': 32.4, 'countToLog': 12, 'otherUnits': ['plate = 216'], 'confidence': 'medium', 'assumptions': 'Medium size'}]}
        meal = {'assumptions': 'Fried, with bone.', 'items': [{'name': 'Chicken Wings', 'category': 'meat', 'grams': 200 if ate else 280, 'inedible': 80, 'calories': 460 if ate else 450, 'protein': 50, 'carbs': 5, 'fat': 26, 'confidence': 'high', 'assumptions': 'Skin eaten'}]}
        body = json.dumps({'choices': [{'message': {'content': json.dumps(wontons if 'wonton' in prompt else meal)}}]}).encode()
        try:
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except OSError:
            print('AI: nobody was listening any more')

    def log_message(self, *_):
        pass


def until(query, value, seconds):
    for _ in range(seconds // 2):
        if sql(query) == value:
            return True
        time.sleep(2)
    return False


def notes():
    return sh('dumpsys notification --noredact')


def slow_ai():
    """Starts the stand-in AI and points the app at it."""
    server = http.server.ThreadingHTTPServer(('127.0.0.1', 11434), SlowAi)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    adb('reverse', 'tcp:11434', 'tcp:11434')
    sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
    sh(f'am force-stop {PKG}')
    settings = f'{DATA}/shared_prefs/settings.xml'
    if 'ai_url_OLLAMA' not in sh(f'cat {settings}'):
        sh(f"sed -i 's#</map>#<string name=\"ai_provider\">OLLAMA</string><string name=\"ai_url_OLLAMA\">http://localhost:11434/v1/</string></map>#' {settings}")
    sh(f'chown $(stat -c %u:%g {DATA}/databases) {settings}; chmod 660 {settings}; restorecon {settings}')
    expect('ai_url_OLLAMA' in sh(f'cat {settings}'), 'the stand-in AI is set up')
    return server


def review(seconds=40):
    """Waits for the answer to open by itself."""
    for _ in range(seconds // 2):
        time.sleep(2)
        if find('Review Meal'):
            return True
    return False


def angles():
    """A quick photo, then a meal from three angles: all of them in one question, one photo for an AI that won't take more, and gone together after a week."""
    server = slow_ai()
    SlowAi.wait = 3
    SlowAi.photos.clear()
    sh(f'pm grant {PKG} android.permission.CAMERA')
    open_diary()
    tap('Scan Meal')
    time.sleep(1)
    tap('Take Photo', scroll=False)
    time.sleep(5)
    expect(find('1 Photo') and find('Multi-Angle') and find('From above', False), 'the camera opens for one photo')
    shot('75_camera', log=True)
    tap('Take the picture', scroll=False)
    time.sleep(4)
    expect(find('Retake') and shows('Add an Angle for Depth'), 'one tap is all a quick scan takes')
    up()
    tap('Retake')
    time.sleep(4)
    tap('Multi-Angle', scroll=False)
    tap('Take the picture', scroll=False)
    time.sleep(3)
    expect(find('✓ Above') and find('45°', False) and find('Photo 2 of up to 3'), 'the camera stays open and says where to stand')
    shot('76_angles', log=True)
    tap('Take the picture', scroll=False)
    time.sleep(3)
    tap('Done (2)', scroll=False)
    time.sleep(3)
    expect(shows('Angle 2 of your meal') and shows('Add One More Angle'), 'two photos can be enough')
    tap('Add One More Angle')
    time.sleep(4)
    tap('Take the picture', scroll=False)
    time.sleep(4)
    expect(shows('Angle 3 of your meal'), 'and a third can still be added')
    shot('77_scan_angles', log=True)
    tap('Estimate with AI', scroll=False)
    expect(review(), 'the estimate arrives')
    expect(SlowAi.photos == [3] and 'Count each food once' in SlowAi.asked[-1], f'all angles are in one question: {SlowAi.photos}')
    photo = sql('SELECT photo FROM MealDraft ORDER BY id DESC LIMIT 1')
    kept = lambda: sh(f'ls {DATA}/files/drafts').count(photo.removesuffix('.jpg'))
    expect(photo and kept() == 3, f'the angles are kept next to the photo: {kept()}')

    back()
    SlowAi.most = 1
    tap('Get a New Estimate')
    time.sleep(1)
    tap('Estimate with AI')
    expect(review(), 'an AI that only takes one photo still gives an estimate')
    expect(SlowAi.photos == [3, 3, 1], f'it was asked again with one photo: {SlowAi.photos}')
    expect(shows("didn't take 3 photos at once", False), 'and the review says so')
    shot('78_one_photo', log=True)
    SlowAi.most = 99
    tap('Confirm & Log to', exact=False, scroll=False)
    time.sleep(2)
    expect(sql(f"SELECT count(*) FROM FoodLogEntry WHERE localImageUri='{photo}'") == '1' and kept() == 3, 'the diary keeps all of them')
    sql(f"UPDATE FoodLogEntry SET date='{today(-8)}' WHERE localImageUri='{photo}'")
    sh(f'touch -t 202601010000 {DATA}/files/drafts/*')
    fresh()
    time.sleep(3)
    expect(kept() == 0, f'after a week they are deleted together: {kept()}')
    alive('several angles')
    server.shutdown()
    server.server_close()


def pieces():
    """Twelve wontons in the photo, and a note that asks for one. The stand-in AI doesn't listen to it, so the app has to. Then what was eaten is counted."""
    server = slow_ai()
    SlowAi.wait = 2
    SlowAi.asked.clear()
    open_diary()
    tap('Scan Meal')
    time.sleep(1)
    # The AI is only asked right away about a photo
    tap('Take Photo', scroll=False)
    time.sleep(5)
    tap('Take the picture', scroll=False)
    time.sleep(4)
    fill_in('Optional Note', 'crab wontons, estimate per 1 pc')
    tap('Estimate with AI', scroll=False)
    expect(review(), 'the estimate arrives')
    expect('countToLog' in SlowAi.asked[-1] and 'unitLabel' in SlowAi.asked[-1], 'the AI was asked for a unit')
    expect(shows('1 pc (~18 g)') and shows('1 pc is 52 kcal', False), 'the review shows what one piece is')
    expect(find('52 kcal'), 'and one is what gets logged')
    shot('80_one_piece', log=True)
    fill_in('Amount', '5')
    time.sleep(1)
    expect(find('260 kcal'), 'five are five times as much')
    tap('Confirm & Log to', exact=False, scroll=False)
    time.sleep(2)
    last = "SELECT amount,unit,amountText,round(grams,3),round(kcal,3),counted FROM FoodLogEntry WHERE name LIKE 'Fried Crab%' ORDER BY id DESC LIMIT 1"
    expect(sql(last) == '5.0|SERVING|5 pcs (90 g)|90.0|260.0|pc', f'the diary has five pieces: {sql(last)}')

    tap('Fried Crab and Cheese Wonton')
    time.sleep(1)
    expect(shows('1 pc is 52 kcal', False) and shows('Weighed on a scale'), 'the food opens in pieces')
    shot('81_pieces', log=True)
    tap('1 pc (~18 g)')
    time.sleep(1)
    expect(find('1 plate (~216 g)') and find('100 g') and find('1 g'), 'every unit is on the list')
    shot('82_units', log=True)
    tap('1 g', scroll=False)
    time.sleep(1)
    expect(find('90'), 'as much food as before, in grams')
    tap('Save', scroll=False)
    time.sleep(2)
    expect(sql(last) == '90.0|GRAM|90 g|90.0|260.0|', f'saved in grams: {sql(last)}')
    tap('Fried Crab and Cheese Wonton')
    time.sleep(1)
    tap('1 g')
    time.sleep(1)
    tap('1 pc (~18 g)', scroll=False)
    time.sleep(1)
    tap('+', scroll=False)
    time.sleep(1)
    tap('Save', scroll=False)
    time.sleep(2)
    expect(sql(last) == '6.0|SERVING|6 pcs (108 g)|108.0|312.0|pc', f'back in pieces, and one more: {sql(last)}')
    alive('counting pieces')
    server.shutdown()
    server.server_close()


def background():
    """Asks a slow AI, leaves the app, and finds the answer on the right day. Then the bones of that meal are weighed."""
    server = slow_ai()
    SlowAi.wait = 8
    SlowAi.asked.clear()

    def draft(note):
        open_diary()
        tap('Scan Meal')
        time.sleep(1)
        fill_in('Cooked Meat (g)', '280')
        fill_in('Optional Note', note)
        tap('Save as Draft (Estimate Later)', scroll=False)
        time.sleep(1.5)
        return sql('SELECT max(id) FROM MealDraft')

    first = draft('wings, has bones and skin')
    tap('Meal to estimate')
    time.sleep(1)
    tap('Estimate with AI')
    time.sleep(1.5)
    expect(shows('Continue in Background') and shows("don't have to wait", False), 'nobody has to wait for it')
    shot('70_estimating', log=True)
    sh('input keyevent 3')
    expect(until(f'SELECT status FROM MealDraft WHERE id={first}', 'PARSED', 60), 'the answer arrives while the app is in the background')
    time.sleep(1)
    seen = notes()
    expect('is ready to check' in seen, 'and a notification says so')
    expect(len(SlowAi.asked) == 1 and 'inedible' in SlowAi.asked[0] and '280 g' in SlowAi.asked[0], f'asked once, about the bones too: {len(SlowAi.asked)}')

    # Ended by Android halfway, and yesterday's
    SlowAi.wait = 20
    launch()
    second = draft('soup with noodles')
    sql(f"UPDATE MealDraft SET date='{today(-1)}' WHERE id={second}")
    fresh()
    open_diary()
    expect(not shows('soup with noodles', False), "today's queue leaves yesterday's meal out")
    up()
    tap('Previous day', scroll=False)
    time.sleep(1)
    tap('Meal to estimate')
    time.sleep(1)
    tap('Estimate with AI')
    time.sleep(4)
    sh('input keyevent 3')
    time.sleep(1)
    sh(f'kill -9 $(pidof {PKG})')
    done = until(f'SELECT status FROM MealDraft WHERE id={second}', 'PARSED', 240)
    expect(done, 'work that Android ended is picked up again')
    if done:
        time.sleep(1)
        expect('From yesterday' in notes(), "the notification says it's about yesterday")
    sh(f'am start -W -n {PKG}/com.example.fitdash.MainActivity -a com.example.fitdash.DRAFT{second} --el draft {second}')
    time.sleep(3)
    expect(shows('Review Meal') if done else shows('Pending Meal'), 'the notification leads to it')
    back()
    back()
    time.sleep(1)
    up()
    expect(find('Yesterday'), 'on the day it was eaten')
    shot('71_yesterday', log=True)

    # The bones, afterwards
    SlowAi.wait = 5
    fresh()
    open_diary()
    tap('Meal to estimate')
    time.sleep(1.5)
    if find('Review and Confirm'):
        tap('Review and Confirm')
    expect(shows('80 g bones left out', False), 'the review says what the numbers leave out')
    tap('Confirm & Log to', exact=False, scroll=False)
    time.sleep(2)
    entry = "FROM FoodLogEntry WHERE name='Chicken Wings' ORDER BY id DESC LIMIT 1"
    expect(sql(f'SELECT kcal,originalGrams,inedibleGrams,mealNote {entry}') == '450.0|280.0|80.0|wings, has bones and skin', f'the entry knows about its bones: {sql(f"SELECT kcal,originalGrams,inedibleGrams,mealNote {entry}")}')
    tap('Chicken Wings')
    tap('Adjust Leftovers / Bones')
    fill_in('Left on the plate (g)', '80')
    expect(shows('280 g − 80 g bones = 200 g eaten') and shows('450 kcal, P 50 g', False), 'the same bones are not taken off twice')
    shot('72_bones', log=True)
    tap('Re-estimate with AI')
    time.sleep(1.5)
    expect(shows('Anything left on the plate?') and shows('nothing comes off its answer a second time'), 'what was typed comes along')
    shot('73_reestimate', log=True)
    tap('Estimate with AI')
    for _ in range(15):
        time.sleep(2)
        if find('Review Estimate'):
            break
    expect(find('Review Estimate'), 'the answer opens by itself when you do wait')
    expect('After I ate, 80 g was left: only bones' in SlowAi.asked[-1] and 'exactly 200' in SlowAi.asked[-1], 'the AI was asked about what was eaten')
    tap('Update', scroll=False)
    time.sleep(2)
    expect(sql(f'SELECT round(kcal),wasteGrams,inedibleGrams,wasteKind {entry}') == '460.0|80.0|80.0|BONES', f'its number counts as it is: {sql(f"SELECT round(kcal),wasteGrams,inedibleGrams,wasteKind {entry}")}')
    expect(sql("SELECT count(*) FROM MealDraft WHERE status!='LOGGED' AND food IS NOT NULL") == '0', 'and nothing is left in the queue')
    shot('74_done')
    alive('estimating in the background')
    server.shutdown()
    server.server_close()


def plates():
    """The foods of one photo are a group: folded, moved one by one, and deleted together."""
    foods = "FoodLogEntry WHERE scan='plate'"
    day = today()
    sh(f'am force-stop {PKG}')
    values = ','.join(f"('{day}','{meal}','{name}','','PHOTO',100,'GRAM','100 g',100,{kcal},10,10,5,'',{i + 1},0,0,{scan})" for i, (name, kcal, meal, scan) in enumerate(
        (('Scan Rice', 200, 'Lunch', "'plate'"), ('Scan Fish', 150, 'Lunch', "'plate'"), ('Scan Greens', 40, 'Lunch', "'plate'"), ('By Hand', 90, 'Lunch', 'NULL'))))
    sh(f'sqlite3 {DB} "INSERT INTO FoodLogEntry(date,meal,name,brand,source,amount,unit,amountText,grams,kcal,protein,carbs,fat,note,at,run,wasteGrams,scan) VALUES {values}"; chown $(stat -c %u:%g {DATA}/databases) {DB}*')
    fresh()
    open_diary()
    expect(shows('Photo scan, 3 foods') and shows('390 kcal', False), 'three foods are one plate with its total')
    shot('29a_plate', log=True)
    shows('Scan Fish')
    hold('Scan Fish')
    tap('Move to meal', scroll=False)
    time.sleep(0.8)
    tap('Lunch', scroll=False, n=len([x for x in nodes() if 'Lunch' in (x[0], x[1])]) - 1)
    tap('Dinner', scroll=False, n=len([x for x in nodes() if 'Dinner' in (x[0], x[1])]) - 1)
    tap('Move', scroll=False)
    time.sleep(1.5)
    expect(sql(f"SELECT meal,count(*) FROM {foods} GROUP BY meal ORDER BY meal") == 'Dinner|1\nLunch|2', f"only that one moves: {sql(f'SELECT meal,name FROM {foods}')}")
    expect(shows('Photo scan, 2 foods'), 'the others stay together')
    tap('Scan options', scroll=False)
    tap('Delete Scan', scroll=False)
    expect(find('Delete 2 foods?'), 'the group is deleted after asking')
    tap('Delete', scroll=False)
    time.sleep(1.5)
    expect(sql(f'SELECT name FROM {foods}') == 'Scan Fish' and sql("SELECT count(*) FROM FoodLogEntry WHERE name='By Hand'") == '1', 'without touching anything else')
    alive('scanned plates')
