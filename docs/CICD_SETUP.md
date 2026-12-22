# CI/CD setup

Earshot uses two GitHub Actions workflows.

| Workflow | Runs on | What it does | Setup needed |
|---|---|---|---|
| [CI](../.github/workflows/ci.yml) | Every push to `main` and every pull request | Lint, unit tests, debug APK, and a check that the app has no network permissions. The debug APK is attached to each run. | None. It already runs. |
| [Release](../.github/workflows/release.yml) | Pushing a tag like `v0.1.0` | Builds a signed release APK, checks its signature and permissions, and publishes a GitHub Release with the APK and its SHA-256 checksum. | A signing key, stored as four repo secrets (steps 1–3 below). |

Dependabot ([config](../.github/dependabot.yml)) opens weekly pull requests to update libraries and Actions. CI tests each one.

## 1. Create a signing key (once, ever)

Android only installs an update if it's signed with the same key as the version already installed. **If you lose this key, phones with Earshot installed can't update; users would have to uninstall and lose their data.** Keep it safe and back it up, for example in a password manager and on an offline drive.

You need `keytool`, which comes with any JDK. Run this **outside the repo folder**, so the key is never committed:

```bash
mkdir -p ~/earshot-signing && cd ~/earshot-signing
```

```bash
keytool -genkeypair -v -keystore earshot-release.jks -alias earshot -keyalg RSA -keysize 4096 -validity 10000
```

It asks for:

- **A keystore password.** Pick a strong one and save it in your password manager. Modern keytool uses the same password for the key itself, so you'll use this one password for both secrets below.
- **Your name, organisation and so on.** These show up in the certificate. You can enter just your name or leave fields blank.

Write down the alias: `earshot`.

## 2. Turn the key into text for GitHub

GitHub secrets hold text, so encode the key file as base64:

```bash
base64 -w0 earshot-release.jks > earshot-release.jks.b64
```

On macOS, use `base64 -i earshot-release.jks -o earshot-release.jks.b64` instead.

## 3. Add four secrets to the repo

The quickest way is the GitHub CLI, run from inside the `~/earshot-signing` folder. Each `gh secret set` without a file prompts you to paste the value, which keeps it out of your shell history.

```bash
gh secret set KEYSTORE_BASE64 --repo VarunVF/earshot < earshot-release.jks.b64
```

```bash
gh secret set KEYSTORE_PASSWORD --repo VarunVF/earshot
```

```bash
gh secret set KEY_ALIAS --repo VarunVF/earshot --body earshot
```

```bash
gh secret set KEY_PASSWORD --repo VarunVF/earshot
```

For `KEY_PASSWORD`, enter the same password as `KEYSTORE_PASSWORD`.

To use the website instead: open the repo › Settings › Secrets and variables › Actions › New repository secret, and add the same four names and values. For `KEYSTORE_BASE64`, paste the whole contents of `earshot-release.jks.b64`.

Then delete the text copy, keeping the `.jks` file and its backups:

```bash
rm earshot-release.jks.b64
```

Check all four are there (values are never shown):

```bash
gh secret list --repo VarunVF/earshot
```

## 4. Make a release

From your local copy of the repo, on an up-to-date `main`:

```bash
git tag v0.1.0
```

```bash
git push origin v0.1.0
```

Watch it under the repo's **Actions** tab. It takes about 5 minutes. When it's done, the APK is on the **Releases** page as `earshot-0.1.0.apk`.

Version tags must look like `v1.2.3`. The workflow turns that into Android's version code (1.2.3 becomes 10203), so every new tag must be a higher version than the last.

## 5. Install on your phone

1. Open the Releases page on your phone and download `earshot-x.y.z.apk`.
2. Open it. Android asks you to allow installs from your browser or file manager the first time.
3. Optional: install [Obtainium](https://github.com/ImranR98/Obtainium) and add `https://github.com/VarunVF/earshot`. It checks GitHub Releases and offers updates, with no Play Store needed.

To check you have a genuine build, compare the APK's SHA-256 with `SHA256SUMS.txt` on the release.

## Optional: protect `main`

So nothing lands on `main` without passing CI: repo › Settings › Branches › Add branch ruleset › target `main` › turn on **Require status checks to pass** and add **Build, lint and test**. Only worth doing once you work through pull requests.

## Troubleshooting

| Problem | Fix |
|---|---|
| Release fails with "KEYSTORE_BASE64 secret is missing" | Step 3 wasn't done, or the secret name is misspelled. Names are case-sensitive. |
| Release fails with "No signed APK was produced" or "keystore password was incorrect" | A password or the alias is wrong. Set the secrets again. The alias is `earshot` unless you chose another. |
| "Tag must look like v1.2.3" | Delete the tag (`git push --delete origin v0.1` and `git tag -d v0.1`) and push a correctly named one. |
| Phone says "App not installed" when updating | The installed copy was signed with a different key, for example a debug build. Uninstall it first. Debug builds install separately as "io.github.varunvf.player.debug", so they don't clash. |
| CI fails at "no network permissions" | A library added a network permission. Remove it in `app/src/main/AndroidManifest.xml` with `tools:node="remove"`, or drop the library. |

## Later: F-Droid

F-Droid builds apps from source itself, so it doesn't use this signing key unless you opt into reproducible builds. When Earshot is ready, open a request at [fdroiddata](https://gitlab.com/fdroid/fdroiddata). The app already avoids the usual blockers: no proprietary libraries, no tracking, no Google services, and no dependency-info blob in the APK.
