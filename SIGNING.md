# Signing

Android only installs an update over an existing app when both were signed with the same key. Without a fixed key, every build has a new one, and updating means uninstalling, which erases your workouts.

## The setup in this repo

The key is `app/fitdash.jks`. It is locked with a long random password, so it can sit in a public repo. The build unlocks it with one secret.

1. Open **Settings > Secrets and variables > Actions > New repository secret**.
2. Name it `SIGNING_PASSWORD`, paste the password, and save.

Keep a copy of the password somewhere private. If it is lost, make a new key as below, then back up, uninstall once and restore. Never commit the password.

To check a build, open its run in the Actions tab. The summary says which key was used.

## Making your own key instead

You need Java on a computer, or [Termux](https://termux.dev) on Android (`pkg install openjdk-17`).

```bash
keytool -genkeypair -keystore fitdash.jks -storetype PKCS12 -alias fitdash -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=FitDash"
```

It asks for a password. Then use the key in one of two ways.

**Replace the locked key.** Use a long random password, because the file is public. Put the new file at `app/fitdash.jks` and update `SIGNING_PASSWORD`.

**Keep the key out of the repo.** Print it as Base64:

```bash
base64 -w0 fitdash.jks      # Linux and Termux
base64 -i fitdash.jks       # Mac
```

Then add these secrets. They take priority over the locked key.

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | the long output above |
| `KEYSTORE_PASSWORD` | your password |
| `KEY_ALIAS` | `fitdash` |
| `KEY_PASSWORD` | your password again |

## Changing keys

The first build with a new key can't install over the old app. In FitDash, go to **Settings > Backup / CSV > Back up**, uninstall, install the new APK, then tap **Restore**.
