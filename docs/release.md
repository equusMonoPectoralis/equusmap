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

1. Update `versionName` and `versionCode` in `android/app/build.gradle.kts`, and `CHANGELOG.md`. Merge when CI is green.
2. `git tag v0.1.0 && git push origin v0.1.0`
3. Approve the run in the Actions tab.
4. Install from the release files in an empty folder: `server/testdata/smoke.sh equusmonopectoralis/equusmap-server 0.1.0`
