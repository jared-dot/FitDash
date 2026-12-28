# What FitDash does

Everything here works without an account and without a server. What needs the internet or a key says so.

There are five tabs. In the signature GTA 6 look, which has no bar at the bottom, the cards and the last rows of the dashboard lead to the same places.

| Tab | Its parts |
| --- | --- |
| **Home** | Your day, your cards and the AI Coach |
| **Food** | Diary, Nutrition, Plan, Recipes |
| **Workouts** | Log, Programs, Analysis, Cardio |
| **Progress** | Overview, Body, Strength, Review |
| **Health** | Recovery, Sleep, Vitals, Wellness |

The magnifying glass on Home finds foods, recipes, exercises, records, pages and settings.

## Home

- **Today** is the first card, and you can do most of it right there: start the workout your program has planned, add a glass of water, say how you are, tick off a dose, and see a fast or planned meals.
- Below it are the cards you choose, in your order, under Settings, **Dashboard Cards**: Strength, Steps, Sleep, Nutrition, Weight, Water, Macros, Micronutrients, Recovery, Wellness and Fasting. Seven presets are a start: Standard, Nutrition, Strength, Weight Loss, Muscle Building, General Health and Minimal. They never change a goal.
- Cards fold in all four looks. A tile in the mini-dashboard unfolds its card and goes there, and each card's buttons lead to the page behind it.
- The **+** button is for what you do most.
- Four looks (GTA 6, Liquid Glass, Swiss Editorial, Warm Paper), each in its original colors or in one of eight palettes: Vibrant, Ocean, Sunset, Forest, Monochrome, Pastel, Berry and Citrus.

## Food

**Diary**

- **Meals of your own.** Rename, reorder, hide or add meals under Settings, **Meals**. What's in your diary stays where it is.
- **Moving foods.** Hold a food to select it, then more by tapping. Move them to another meal or day, copy or delete them.
- **Photo scans stay together.** Everything found in one photo is a group with its own total. Fold it, move or delete all of it, or take single foods out.
- **Water and caffeine** are logged below your meals, with an estimate of how much caffeine is still active.
- **Planned meals** wait at the top of their day until you tick them.
- **What Fits Today** suggests your own foods and recipes for the calories and macros you have left. It's arithmetic, not AI.

**Nutrition**, for the day that's open in the diary

- 31 nutrients, from fiber and sodium to vitamin B12. A food that doesn't list a nutrient counts as unknown, never as zero, and the page says how many of your foods do. Set a minimum, a maximum, a range, or just watch it. Tap a nutrient for the foods it came from.
- **Allergies & diet.** Milk, gluten, nuts, shellfish and others, plus vegetarian and vegan. Foods with a listed or likely match are marked. It only knows what a database says about a food, so always read the package.
- **Food quality** is on each food: what speaks for it and what doesn't, in words. There's no single score.

**Plan** is a week of meals, with planned next to eaten, and a shopping list made from it.

**Recipes** scale to any number of servings, with prep and cooking time, steps and tags. Import one from a link when the website describes its recipe the way search engines read it. Log or plan one from the list.

## Workouts

**Log**

- **Supersets.** Hold an exercise, tap the link, tap the others and confirm. Unlinking works the same way.
- **RPE or RIR** and **warm-up** for each set, if you want them. Warm-ups don't count toward records or volume.
- **The next step.** When you open an exercise, FitDash suggests a weight and reps from your last workout with it, and says why. **Plates** shows what goes on each side of the bar.
- What your program has for a day is at the top of it, and its days are gold in the calendar.
- A finished day says which muscles it trained.

**Programs** of several weeks from your routines, with phases such as a deload. The routines are on the same page.

**Analysis**

- **Muscle map.** Weekly sets for 18 muscles on an anatomical body, front and back. Tap a muscle for its sets, and again for its exercises and the last 12 weeks. Gold is under your target, green is in range, orange is over, and each also has a sign and a word.
- **Balance** between pushing, pulling, legs and core.
- **Load & Recovery** compares this week with the last four, and suggests a lighter week only when more than one sign points to it.
- **Consistency** and every **Personal Record**.

**Cardio** with pace, distance and records, from your own entries and from connected apps, each once.

## Progress

- **Overview** compares the last 7 or 30 days with the ones before.
- **Body**: weight, body fat and lean mass, your pace and a goal date, a note when your weight has stood still, measurements, DEXA scans, and progress photos that stay on this phone and out of backups and the gallery.
- **Strength**: your level from six core lifts, the line of each lift, and your latest records.
- **Review**: the year so far, and reports with any mix of your numbers, compared with the period before and exported as CSV.

## Health

- **Recovery** puts what's known side by side: sleep, heart rate variability, resting heart rate, training load and soreness, each against your own normal. There's no made-up score. Below are blood oxygen, breathing rate and VO2 max, if your watch or ring shares them.
- **Sleep**: stages, sleep debt, and how steady your bedtimes are.
- **Vitals**: blood pressure and blood glucose. Each reading says whether you typed it in or an app shared it, and one that arrives twice is kept once.
- **Wellness**: mood and a check-in for energy, stress, soreness, motivation and hunger, today's doses, a fasting timer with windows from 10 to 20 hours, and water. Each has its own history.

These pages describe your numbers. They don't diagnose anything, and they don't replace a doctor.

## Reminders

Water, weigh-in, meals, workout, check-in, fasting, medication and progress photos, each switched on by itself and with its own times. A reminder checks first whether it's still needed, so nothing shows up for what you've already done. Android may delay them by a few minutes to save power.

## Without opening the app

- **Quick Settings tile**: edit the tiles in Android's quick settings and drag in Add Water.
- **Widgets** for water and fasting next to the five that were already there.
- **App shortcuts**: hold FitDash's icon.
- **NFC tags**: under Settings, Quick Logging & Automation, write a tag for water, a food or a recipe. Tapping it asks before it logs.
- **Tasker, MacroDroid and similar**: turn on *Let Other Apps Log* on the same page, then send a broadcast.

| | |
| --- | --- |
| Action | `com.example.fitdash.LOG` |
| Package | `com.example.fitdash` |
| Extra | `log` with `fitdash://water/250`, `fitdash://caffeine/95`, `fitdash://recipe/ID` or `fitdash://food/ID` |

It's off until you turn it on. While it's on, any app on the phone can add entries this way. None can read or delete anything.

## Good to know

- AI estimates, Quick Add and FatSecret don't list vitamins and minerals. The label scanner reads calories and the three macros.
- Body weight and lifting are in pounds. The plate calculator also does kilograms, and water, distance, tape and glucose have their own units under Settings, **Units**.
- The AI coach sees what you logged and nothing else. It never changes anything by itself: an estimate waits until you confirm it.
