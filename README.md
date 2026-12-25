<p align="center">
  <a href="https://github.com/jared-dot/FitDash/releases/latest"><img src="docs/hero.webp" width="100%" alt="FitDash. Your whole day, at a glance. Three phones with the dashboard in different looks, the middle one scrolling through workouts, steps, sleep, food and weight."></a>
</p>

<p align="center">
  <b>Workouts, food, steps, sleep and weight on one screen.</b><br>
  Open it, look, close it. No feed, no ads, no account.
</p>

<p align="center">
  <a href="https://github.com/jared-dot/FitDash/releases/latest"><img src="docs/download.webp" width="320" alt="Download for Android"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/github/v/release/jared-dot/FitDash?style=flat-square&label=version&color=F2A7C3&labelColor=141419" alt="Newest version">
  <img src="https://img.shields.io/badge/Android-8.0%2B-7FE3CF?style=flat-square&labelColor=141419" alt="Android 8.0 or newer">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-B9A2FF?style=flat-square&labelColor=141419" alt="Kotlin and Jetpack Compose">
  <img src="https://img.shields.io/github/actions/workflow/status/jared-dot/FitDash/build.yml?branch=main&style=flat-square&label=build&labelColor=141419" alt="Build status">
</p>

<br>

## Four looks. One tap.

<img src="docs/looks.webp" width="100%" alt="The same dashboard changing from GTA 6 to Liquid Glass in light and dark, Swiss Editorial and Warm Paper">

Start with the phone from a certain neon-soaked city. Switch to glass, print or paper whenever you feel like it. Three of the four come in light and dark, with six accent colors.

## Glass that behaves like glass

<img src="docs/glass.webp" width="100%" alt="A clear lens sliding along the navigation bar, bending the icons under it, in light and dark">

Slide your finger along the bar and a lens lifts off, bending every icon it passes. Nothing here is a picture of glass. It's drawn live from whatever is behind it.

## Every rep, remembered

<img src="docs/strength.webp" width="100%" alt="A strength graph, a finished workout and strength standards from Beginner to Elite">

Tap a set, get your rest timer, move on. FitDash knows what you lifted last time, spots your records, and tells you where you stand: five levels from Beginner to Elite, measured against your own bodyweight.

<img src="docs/drag.webp" width="100%" alt="Holding an exercise turns the workout into a compact list, and one is dragged from the bottom to the top">

Bench taken? Hold an exercise and drag it somewhere else, or swap it for another one without losing a set.

## Photo in. Macros out.

<img src="docs/food.webp" width="100%" alt="An estimated meal under review, the food diary, and taking the bones off a portion">

Snap the plate, scan the barcode or the Nutrition Facts label, search millions of foods, or just type 450 kcal and be done. Weighed your adobo with the bones in? Take them off. It does the subtraction.

## A coach that did the math

<img src="docs/coach.webp" width="100%" alt="The coach's advice for today in three looks: 65 grams of protein left, and a 13 minute walk to close the ring">

"65 g of protein left with 716 kcal to spend." That's the kind of advice you get, because the coach sees your day before it opens its mouth: every food, every set, how hard it felt and what you wrote next to it. Use a free AI key, or copy the prompt into any AI app you already have.

## Everything in one place

<img src="docs/health.webp" width="100%" alt="Sleep, steps and a weight trend">

Your watch, your scale and your other apps already share with Health Connect. FitDash picks it all up from there, and can send your meals and workouts back. Rather skip the middleman? Connect Google Health directly under Apps & Devices.

## Off the app, still on it

<img src="docs/timer.webp" width="100%" alt="The rest timer as a notification with buttons, next to a home screen with FitDash widgets">

The countdown stays in your notification shade with its own buttons. Glass widgets keep your rings on the home screen.

<br>

<details>
<summary><b>The full list</b></summary>
<br>

**Training**
- Workout log with routines, supersets, records, notes, estimated one-rep max, history and graphs
- Hold to select, drag to reorder, replace or delete exercises, with a check mark on everything you finish
- Strength level from six core lifts, with primary and secondary sets kept apart
- Imports FitNotes CSV files and exports them again

**Food**
- Diary with calories and macros as eaten, left, or as a share of your calories
- Search in Open Food Facts and USDA right away, and in FatSecret with a free key of your own
- Barcode scanner that works without any setup, asks one database after the other, and remembers what it found for when you're offline
- Nutrition Facts scanner for American and Canadian labels. It reads them on your phone, without a connection and without AI
- Meal photos estimated against a scale, your hand or an object, and always yours to check before they count
- One photo for a quick scan, or up to three angles when a bowl or a piled plate needs depth
- Counted the way you eat it: by the piece, slice, wing, scoop or cup, with 100 g and 1 g always there
- Bones and leftovers weighed after the meal, without taking off what the estimate had left out already
- AI work that goes on in the background, with a queue for each day
- Quick Add, recipes, copied meals, pending meals, leftovers and bones
- Imports MyFitnessPal exports

**Body and habits**
- Apps & Devices: Health Connect by default, Google Health directly with your own free OAuth client, and Renpho scales through Health Connect. You pick which one comes first, and nothing is counted twice
- Weight and body fat trends, DEXA scans, and a weekly check on whether your pace fits your goal
- Steps judged by the hours you're really up, sleep debt, and a bedtime reminder

**AI, if you want it**
- One setup for the coach, meals and food estimates: Gemini, OpenRouter, Groq or your own Ollama
- No key? Every AI feature also works by copying a prompt and pasting the answer

**Yours**
- Everything is stored on your phone, and API keys are encrypted
- Backup and restore in one file
- Updates arrive inside the app

</details>

## Get it

1. **[Download the newest APK](https://github.com/jared-dot/FitDash/releases/latest)** on your phone and open it.
2. Android asks once whether your browser may install apps. Allow it.
3. The setup guide works out your calories, lets you pick a look and connects Health Connect. It takes about a minute.

After that, FitDash tells you when there's a new version and downloads it. You only confirm.

<details>
<summary><b>Build it yourself</b></summary>
<br>

You need JDK 21, Gradle 9.8 and the Android 37 SDK.

```bash
git clone https://github.com/jared-dot/FitDash.git
cd FitDash
gradle assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug`. Every push to `main` also builds one on GitHub in a few minutes. Before a release, the app is also walked through on real Android versions in emulators. [SIGNING.md](SIGNING.md) explains the signing key.

</details>

## Credits

Built by **Jared Alasa-as**. FitDash is free. If it helps you, you can [support it on Ko-fi](https://ko-fi.com/jarednazarethalasaas).

<a href="https://ko-fi.com/jarednazarethalasaas"><img src="https://img.shields.io/badge/Support%20on-Ko--fi-F2A7C3?style=flat-square&logo=kofi&logoColor=F2A7C3&labelColor=141419" alt="Support on Ko-fi"></a>

## Small print

The screenshots are the real app with made-up data. Calories, body fat and strength levels are estimates, not medical advice.

Built with [Haze](https://github.com/chrisbanes/haze) for the glass (Apache 2.0), the [Inter](https://rsms.me/inter/) and [Lora](https://github.com/cyrealtype/Lora-Cyrillic) typefaces (OFL), and food data from [Open Food Facts](https://world.openfoodfacts.org) (ODbL), USDA FoodData Central and fatsecret.

FitDash is a personal project. It isn't connected to Rockstar Games, Apple, Google, FitNotes, MyFitnessPal or any other company named here.
