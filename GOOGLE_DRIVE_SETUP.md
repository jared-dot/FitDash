# Google Drive Backup: One-Time Setup

FitDash can keep a compressed copy of your data in a hidden folder of your own Google Drive. It's optional. Without it, FitDash works fully offline, and you can still save and open backup files on your phone.

Google only opens its sign-in for apps it knows, so this takes a project of your own in Google Cloud. It's free and takes about ten minutes, once. There is no FitDash server.

**Shortcut:** Settings, Backup & Sync, Setup Guide has the same steps, with your own package name and SHA-1 ready to copy.

## 1. Project

Open the [Google Cloud Console](https://console.cloud.google.com/apis/credentials) and create a project, or pick one you have.

## 2. Google Drive API

[Turn on the Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com) for that project.

## 3. Consent screen and test users

Open the [consent screen](https://console.cloud.google.com/apis/credentials/consent).

- Choose **External**, and fill in the app's name and your email address.
- Add your own Google account under **Test users**. Only test users can sign in while the project is in Testing.
- The only permission FitDash asks for is `https://www.googleapis.com/auth/drive.appdata`. It opens a hidden folder that belongs to FitDash. FitDash can't see any of your files.

## 4. Android client

Under [Credentials](https://console.cloud.google.com/apis/credentials), choose **Create credentials**, **OAuth client ID**, **Android**:

| | |
|---|---|
| Package name | `com.example.fitdash` |
| SHA-1 | shown in the app under Setup Guide |

The SHA-1 belongs to the key the app is signed with. All releases on GitHub have the same one. If you build FitDash with a key of your own, it's a different one, so always copy it from the app you installed.

You don't have to enter this client's ID anywhere.

## 5. Web client

Create one more OAuth client ID, this time of the type **Web application**. Leave its other fields empty. Its client ID ends in `.apps.googleusercontent.com`, and this is the one FitDash needs.

**In the app:** paste it into Settings, Backup & Sync, Setup Guide. The button works right away, without a new build.

**In your own builds:** any one of these puts it in from the start.

- GitHub Actions: a repository **variable** called `GOOGLE_WEB_CLIENT_ID`, under Settings, Secrets and variables, Actions, Variables
- Gradle: `gradle assembleDebug -PgoogleWebClientId=….apps.googleusercontent.com`
- An environment variable called `GOOGLE_WEB_CLIENT_ID`

A client ID isn't a secret, but it's yours, so none is in this repository. Without one, the button is off and says so.

## What's stored

One file, `fitdash_state.json.gz`, in your Drive's [appDataFolder](https://developers.google.com/workspace/drive/api/guides/appdata). It's what a backup file on your phone has: workouts, food, weigh-ins, trackers and settings. API keys, sign-ins and photos are never in it. Google encrypts it on the way and in Drive. It isn't end-to-end encrypted.

The three newest backups are kept.

## When it syncs

- Right after signing in, and with Back Up Now
- By itself, a few minutes after you log or change something, when there's a connection

Nothing is ever replaced without asking when both sides have data of their own:

| This phone | Google Drive | What happens |
|---|---|---|
| Has data | Nothing yet | Backs up |
| Has data | The backup this phone made | Backs up what's new |
| Empty | A backup | Offers to restore with one tap |
| Has data | A backup from another phone | Shows both, and you choose |
| Any | A backup from a later version | Leaves it alone and asks you to update |

A restore can be undone right after.

## Signing out, and removing access

- **Sign Out** keeps your data on the phone, unless you ask to erase it. The backup stays in Drive.
- **Removing FitDash in Google Drive** (Settings, Manage Apps) deletes the hidden folder and the backup for good. Save a backup file on your phone first if you plan to.

## If something doesn't work

| It says | Do this |
|---|---|
| Not configured in this build | Step 5 is missing |
| Google doesn't know this copy of FitDash | Compare the package name and SHA-1 in step 4 with the ones in the app. A new client can take a few minutes |
| Google didn't accept the sign-in | Add your account as a test user in step 3, and check that the ID in the app is the web client's |
| The Google Drive API is off | Step 2 |
