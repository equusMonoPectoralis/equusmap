# Publish a release

For maintainers. Nothing is published without a `v*` tag and a manual approval.

## Once: create the secrets yourself

Never paste a secret in an issue, a chat or a commit.

1. **Approval.** GitHub, Settings, Environments, New environment: `release`. Tick "Required reviewers" and add yourself.
2. **Docker Hub.** hub.docker.com, Account settings, Personal access tokens, Generate: permission "Read, Write, Delete" (needed to update the description). In the `release` environment, add the secrets `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN`.
3. **Android key.** On your own computer, outside the repository:

   ```sh
   keytool -genkeypair -keystore equusmap.jks -alias equusmap -keyalg RSA -keysize 4096 -validity 10000 -dname CN=equusMap
   base64 -w0 equusmap.jks > equusmap.jks.base64
   ```

   Add the content of `equusmap.jks.base64` as `ANDROID_KEYSTORE_BASE64` and its password as `ANDROID_KEYSTORE_PASSWORD`, then delete the `.base64` file. Keep `equusmap.jks` and the password in two safe places: without them, no installed app can ever be updated.

## Each time

1. Update `versionName` and `versionCode` in `android/app/build.gradle.kts`, `CHANGELOG.md` with the date, and `fastlane/metadata/android/*/changelogs/CODE.txt` (500 characters at most). Merge when CI is green.
2. `git tag v0.3.0 && git push origin v0.3.0`
3. In the Actions tab, approve twice: the signature of the APK files, then the publication of the image. The release page comes last, so a failure never leaves a page without its files.
4. Install from the release files in an empty folder: `server/testdata/smoke.sh equusmonopectoralis/equusmap-server 0.3.0`

A published version is never replaced. If it is wrong, publish the next one.

## F-Droid

The recipe is [fdroid/io.github.equusmap.yml](fdroid/io.github.equusmap.yml); the texts and pictures are in `fastlane/`. F-Droid builds the tag itself, compares with the universal APK of the release, and distributes that one, with the key of the project. This works only while the build is reproducible: two builds of the same commit must give the same file.

1. Publish the release first. Put the commit of the tag and the SHA-256 of the certificate, given on the release page, in the recipe.
2. Fork [fdroiddata](https://gitlab.com/fdroid/fdroiddata), add the recipe as `metadata/io.github.equusmap.yml` in a branch `io.github.equusmap`, and open a merge request.
3. Later versions are found by themselves from the tags.

F-Droid asks for six months of public development, or proof that the app has users. Before that, a request may be refused.
