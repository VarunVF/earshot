# CI/CD setup

Earshot uses two GitHub Actions workflows.

| Workflow | Runs on | What it does | Setup needed |
|---|---|---|---|
| [CI](../.github/workflows/ci.yml) | Every push to `main` and every pull request | Lint, unit tests, debug APK, and a check that the app has no network permissions. The debug APK is attached to each run. | None. It already runs. |
| [Release](../.github/workflows/release.yml) | **Run workflow** on GitHub, or pushing a tag like `v0.1.0` | Builds a signed release APK, checks its signature and permissions, and publishes a GitHub Release with the APK and its SHA-256 checksum. | A signing key stored as four repo secrets: one script, step 1 below. |

Dependabot ([config](../.github/dependabot.yml)) opens weekly pull requests to update libraries and Actions. CI tests each one.

## 1. Set up signing (once, ever)

Android only installs an update if it's signed with the same key as the copy already installed. **If you lose the key or its password, installed copies of Earshot can never be updated**; people would have to uninstall and lose their data.

From your copy of the repo, run:

```bash
scripts/setup-release-signing.sh
```

It asks you to choose a password (save it in your password manager first), then:

- creates the key at `~/earshot-signing/earshot-release.jks`, outside the repo so it's never committed
- stores the four secrets the Release workflow needs in the repo: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`, `KEY_ALIAS`
- prints the certificate's SHA-256 fingerprint, which is public and lets anyone check a release came from you

The password is never written to disk, shown, or saved in shell history. Running the script again reuses the existing key rather than replacing it.

**Then back up two things:** the `.jks` file (as a password-manager attachment, or on a USB drive) and the password. Those are the only copies; GitHub secrets can't be read back.

To use a key you already have instead (for example, one from another app), pass its path. The script asks for its alias and password:

```bash
scripts/setup-release-signing.sh ~/path/to/existing.jks
```

<details>
<summary>Doing it by hand instead</summary>

```bash
keytool -genkeypair -keystore earshot-release.jks -storetype PKCS12 -alias earshot -keyalg RSA -keysize 4096 -validity 10000
```

```bash
base64 -w0 earshot-release.jks | gh secret set KEYSTORE_BASE64 --repo VarunVF/earshot
```

```bash
gh secret set KEYSTORE_PASSWORD --repo VarunVF/earshot
```

```bash
gh secret set KEY_PASSWORD --repo VarunVF/earshot
```

```bash
gh secret set KEY_ALIAS --repo VarunVF/earshot --body earshot
```

The two password secrets take the same password. On the website, the same four secrets go under repo › Settings › Secrets and variables › Actions.
</details>

## 2. Make a release

Either way takes about 5 minutes, after which `earshot-x.y.z.apk` appears on the **Releases** page.

**From GitHub (works on your phone):** repo › **Actions** › **Release** › **Run workflow**, type a version such as `0.2.0`, and run it. The workflow creates the `v0.2.0` tag itself.

**From the command line:**

```bash
git tag v0.2.0 && git push origin v0.2.0
```

Versions must look like `1.2.3`, and each release must be higher than the last. The workflow turns the version into Android's version code (1.2.3 becomes 10203), and Android refuses to update to a lower code.

## 3. Install on your phone

1. Open the Releases page on your phone and download `earshot-x.y.z.apk`.
2. Open it. Android asks you to allow installs from your browser or file manager the first time.
3. Optional: install [Obtainium](https://github.com/ImranR98/Obtainium) and add `https://github.com/VarunVF/earshot`. It checks GitHub Releases and offers updates, with no Play Store needed.

To check you have a genuine build, compare the APK's SHA-256 with `SHA256SUMS.txt` on the release.

## Optional: protect `main`

So nothing lands on `main` without passing CI: repo › Settings › Branches › Add branch ruleset › target `main` › turn on **Require status checks to pass** and add **Build, lint and test**. Only worth doing once you work through pull requests.

## Troubleshooting

| Problem | Fix |
|---|---|
| Release fails with "KEYSTORE_BASE64 secret is missing" | Step 1 wasn't done. Run `scripts/setup-release-signing.sh`. |
| Release fails with "No signed APK was produced" or "keystore password was incorrect" | A secret is wrong. Run the setup script again; it reuses your key and rewrites the secrets. |
| "Version must look like 1.2.3" | Run it again with a correct version. For a mistyped tag, delete it (`git push --delete origin v0.1` and `git tag -d v0.1`) first. |
| Phone says "App not installed" when updating | The installed copy was signed with a different key, for example a debug build. Uninstall it first. Debug builds install separately as "io.github.varunvf.player.debug", so they don't clash. |
| CI fails at "no network permissions" | A library added a network permission. Remove it in `app/src/main/AndroidManifest.xml` with `tools:node="remove"`, or drop the library. |

## Later: F-Droid

F-Droid builds apps from source itself, so it doesn't use this signing key unless you opt into reproducible builds. When Earshot is ready, open a request at [fdroiddata](https://gitlab.com/fdroid/fdroiddata). The app already avoids the usual blockers: no proprietary libraries, no tracking, no Google services, and no dependency-info blob in the APK.
