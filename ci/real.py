"""The published 0.9.1 finds the published 1.0.0 by itself, downloads it and installs it, with everything still there."""
import subprocess, sys, time, traceback
from phone import *
SETS="INSERT INTO SetEntry(date,exercise,category,weight,reps,notes,position,superset,done,sessionRole,roleFrom) VALUES('2026-12-20','Flat Barbell Bench Press','Chest',145,6,'',0,0,1,'PRIMARY','YOU'),('2026-12-20','Lat Pulldown','Back',130,8,'',1,0,1,'SECONDARY','IMPORT');INSERT INTO BodyEntry VALUES('2026-12-20',172.4,18.2,'Manual');"
def go():
    print(adb('install','old.apk')); launch(); time.sleep(3); skip_setup(); sh(f'am force-stop {PKG}'); open('s.sql','w').write(SETS); adb('push','s.sql','/sdcard/s.sql'); print(sh(f'sqlite3 {DB} < /sdcard/s.sql 2>&1; chown $(stat -c %u:%g {DATA}/databases) {DB}*')); before=sql('SELECT * FROM SetEntry')
    sh(f"sed -i '/update_checked_at/d' {DATA}/shared_prefs/settings.xml")  # it looks once an hour, and the first start was a moment ago
    print('PREFS',sh(f"grep update {DATA}/shared_prefs/settings.xml")); print('RATE',subprocess.run("curl -s https://api.github.com/rate_limit | head -12; curl -s -o /dev/null -w '%{http_code}' https://api.github.com/repos/jared-dot/FitDash/releases/latest",shell=True,capture_output=True,text=True).stdout)
    launch(); time.sleep(8); shot('01_banner'); expect(shows('FitDash 1.0.0 is out'),'0.9.1 says that 1.0.0 is out'); print('PREFS',sh(f"grep update {DATA}/shared_prefs/settings.xml"))
    if not find('FitDash 1.0.0 is out'):
        for i in range(4):
            fresh(); tap('Settings'); tap('Check for Updates'); time.sleep(6); shot(f'01b_asked{i}'); print('ASKED',texts()[-25:])
            if find('Download & Install'): break
            time.sleep(150)
    else: tap("See What's New"); time.sleep(1)
     shot('02_notes'); tap('Download & Install',scroll=False)
    for _ in range(30):
        time.sleep(4)
        if find('Allow and Install') or find('Install') or find('Try Again'): break
    shot('03_downloaded'); print('READY',texts())
    if find('Allow and Install'): tap('Allow and Install',scroll=False); time.sleep(2)
    hit=find('Allow from this source')
    if hit: touch(hit[2],hit[3]); time.sleep(2)
    if find('Allow from this source'): back()
    time.sleep(3)
    if not (find('Update') or find('Install')): launch(); time.sleep(4)
    if find('Install') and not find('Update'): tap('Install',scroll=False); time.sleep(3)
    shot('04_installer'); print('INSTALLER',texts()); tap('Update',scroll=False); time.sleep(20); v=sh(f'dumpsys package {PKG} | grep versionName'); print(v); expect('1.0.0' in v,'1.0.0 is installed over 0.9.1')
    launch(); time.sleep(5); shot('05_new'); expect(not find('Skip Setup') and not find('FitDash 1.0.0 is out'),'and opens without the guide or the banner'); expect(sql('SELECT * FROM SetEntry')==before,'every set is still there'); expect(find('Open Workout Log') or shows('Open Workout Log'),'in the look it had before'); alive('start')
    tap('Settings'); tap('Swiss Editorial'); time.sleep(1.5); tap('Home',scroll=False); time.sleep(1); shot('06_swiss'); tap_last('Workouts'); time.sleep(1); tap_last('Workouts'); time.sleep(1); shot('07_exercises'); alive('fields')
boot()
try: go()
except Exception: traceback.print_exc(); fail('go'); shot('zz')
print('CRASHES',adb('logcat','-d','-s','AndroidRuntime:E')[:3000]); print('PROBLEMS',problems); sys.exit(1 if problems else 0)
