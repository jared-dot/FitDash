# What FitDash does

Everything here works without an account and without a server. What needs the internet or a key says so.

**All Trackers**, at the end of the dashboard, opens every page below. The magnifying glass there searches foods, recipes, exercises, records, pages and settings at once.

## Dashboard

- Choose which cards show and in what order, under Settings, **Dashboard Cards**: Strength, Steps, Sleep, Nutrition, Weight, Water, Macros, Micronutrients, Recovery and Habits.
- Seven presets: Standard, Nutrition, Strength, Weight Loss, Muscle Building, General Health and Minimal. A preset only changes the cards, never a goal.
- Cards fold in all four looks. A tile in the mini-dashboard unfolds its card and goes there.
- The **+** button logs food, water, weight, a workout, mood and more. You choose what's in it.
- Four looks (GTA 6, Liquid Glass, Swiss Editorial, Warm Paper), each in its original colors or in one of eight palettes: Vibrant, Ocean, Sunset, Forest, Monochrome, Pastel, Berry and Citrus.

## Food

- **Meals of your own.** Rename, reorder, hide or add meals under Settings, **Meals**. What's in your diary stays where it is.
- **Moving foods.** Hold a food to select it, then more by tapping. Move them to another meal or day, copy or delete them.
- **Photo scans stay together.** Everything found in one photo is a group with its own total. Fold it, move or delete all of it, or take single foods out.
- **Nutrients.** 31 of them, from fiber and sodium to vitamin B12. A food that doesn't list a nutrient counts as unknown, never as zero, and the page says how much of your day it's based on. Set a minimum, a maximum, a range, or just watch it. Tap a nutrient for the foods it came from.
- **Food quality.** What speaks for a food and what doesn't (protein, fiber, sugar, sodium, saturated fat), in words. There's no single score.
- **Allergies & diet.** Milk, gluten, nuts, shellfish and others, plus vegetarian and vegan. Foods with a listed or likely match are marked. It only knows what a database says about a food, so always read the package.
- **Meal Plan** for the week, with recipes or foods, and a **Shopping List** made from it. A planned meal counts once you tick it.
- **Recipes** with servings that scale, prep and cooking time, steps and tags. Import one from a link when the website describes its recipe the way search engines read it.
- **What Fits Today** suggests your own foods and recipes for the calories and macros you have left. It's arithmetic, not AI.

## Habits

- **Water** with a target, cup sizes and history. **Fasting** with a countdown and windows from 10 to 20 hours. **Mood** and a **Daily Check-in** for energy, stress, soreness, motivation and hunger.
- **Caffeine** with an estimate of how much is still active. **Medication & Supplements** with doses and reminders.

## Training

- **Supersets.** Hold an exercise, tap the link, tap the others and confirm. Unlinking works the same way.
- **RPE or RIR** and **warm-up** for each set, if you want them. Warm-ups don't count toward records or volume.
- **The next step.** When you open an exercise, FitDash suggests a weight and reps from your last workout with it, and says why.
- **Muscle Map.** Weekly sets for 18 muscles on an anatomical body, front and back. Tap a muscle for its sets, and again for its exercises and the last 12 weeks. Gold is under your target, green is in range, orange is over, and each also has a sign and a word. Muscles that only help count half, and you can change that.
- **Programs** of several weeks from your routines, with phases such as a deload.
- **Load & Recovery** compares this week with the last four, and suggests a lighter week only when more than one sign points to it.
- **Personal Records** with everything you've set, **Consistency**, **Plate Calculator** in pounds or kilograms, and **Cardio** with pace, distance and records.

## Body and health

- **Measurements**, your own ones too. **Progress Photos** that stay on this phone and out of backups and the gallery.
- **Weight Trend & Goals**: your pace, a goal date when you're heading there, a body fat goal, and a note when your weight has stood still.
- **Sleep Details** and **Heart & Recovery**: stages, sleep debt, heart rate variability, resting heart rate, blood oxygen, breathing rate and VO2 max, each compared with your own normal. They appear only if your watch or ring shares them.
- **Blood Pressure** and **Blood Glucose**, typed in or from Health Connect.

These pages describe your numbers. They don't diagnose anything, and they don't replace a doctor.

## Insights

- **Reports**: any mix of your numbers over any period, compared with the period before, and exported as CSV.
- **Year in Review**: the year on one page, to share as text.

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
