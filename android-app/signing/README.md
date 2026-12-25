# Signing key

The first versions were signed with a key that is public in this repository. Anybody could build an "update" with it.
From the next version on the app is signed with a secret key.

**Once, on your own Windows PC**

1. Download `new-key.ps1`, right-click it, *Run with PowerShell*.
2. GitHub opens. Name: `ANDROID_KEY`. Paste into *Secret*, *Add secret*.
3. Copy the folder `Documents\Slengine-Schluessel` to a USB stick. Without this key there can never be an update again.

Nobody has to reinstall: Android 9 and newer learn the new key with the update and then refuse the old one.
Android 8 does not know key changes and keeps trusting the old key.

`sign.sh` does the signing in GitHub Actions. `signing-test.yml` tries everything with a throwaway key on Android 8, 9, 11 and 15.
