# Keys and connections

FitDash works without any of this. Keys are encrypted on your phone, and they're left out of backups.

## AI, for the coach and meal photos

Settings, AI & Coach, **AI Provider**. One setup is used for everything.

| Provider | Where to get a key | Costs |
| --- | --- | --- |
| Gemini | [aistudio.google.com](https://aistudio.google.com) | Has a free tier |
| OpenRouter | [openrouter.ai/keys](https://openrouter.ai/keys) | Pick a model that ends in `:free` and accepts images |
| Groq | [console.groq.com/keys](https://console.groq.com/keys) | Has a free tier |
| Ollama | No key. It runs on a computer of yours | Free |

1. Choose the provider and tap **Get an API Key**. Its website opens.
2. Create a key, copy it, go back and paste it.
3. Tap **Test Connection**. It says what's wrong if the answer isn't right.

No key? Every AI feature can also copy its prompt for an AI app you already use, and read the answer you paste.

## Food databases

Settings, Food, **Food Databases**.

- **Open Food Facts**: nothing to do.
- **USDA**: works right away with a shared key, for about 30 searches an hour. Your own is free by email from [fdc.nal.usda.gov](https://fdc.nal.usda.gov/api-key-signup).
- **FatSecret**: needs a free developer account at [platform.fatsecret.com](https://platform.fatsecret.com). Paste the Consumer Key and the Consumer Secret.

## Health Connect

Settings, **Apps & Devices**, **Health Connect**. This is the easiest way in: most watches, rings and scales can share with it. In the other app's settings, look for Health Connect and allow sharing. Then allow FitDash to read what you want it to have. Anything you don't allow is simply not shown.

## Google Health, directly

Settings, **Apps & Devices**, **Google Health**. Google asks everyone for a project of their own. It's free. The page in the app has these steps too, with the package name and SHA-1 to copy.

1. Create a project in Google Cloud and turn on the Google Health API.
2. Under *Audience*, choose External and add your own Google account as a test user.
3. Under *Data Access*, add the read-only Google Health scopes for activity, sleep, and health metrics.
4. Under *Clients*, create an Android client with FitDash's package name and SHA-1. In its Advanced Settings, turn on the custom URI scheme.
5. Paste its client ID into FitDash and connect.

- While the project is in *Testing*, Google ends the sign-in after 7 days. Publishing it under Audience stops that.
- FitDash only asks to read: steps, sleep, heart, weight, body fat, activities and recovery readings.

## What FitDash doesn't connect to directly

| App | Why, and what works |
| --- | --- |
| Garmin, COROS | Their interfaces are only open to approved companies. Share through Health Connect if the app offers it |
| Strava | A direct connection needs a secret that an app without a server can't keep safe. Health Connect works |
| Oura, Withings, Polar | Share through Health Connect if the app offers it |
| Fitbit, Samsung Health | Through Google Health or Health Connect |
| Mealie, Tandoor | Import a recipe from its original web page instead |
