# Release

Releases go to Maven Central. A version on Central is permanent: it can
not be deleted or replaced.

1. `./gradlew format build` passes.
2. Set the version in the `README.md` dependency line to `X.Y.Z`.
3. Commit and push to `main`. Wait for CI to pass.
4. Create the release: `gh release create vX.Y.Z --generate-notes`
5. Check that the `Publish` workflow passes. The version shows on
   https://central.sonatype.com/artifact/com.theolincke/jlocalstorage
   after 10-30 minutes.

## Manual release

Needs `mavenCentralUsername`, `mavenCentralPassword`, `signingInMemoryKey`
and `signingInMemoryKeyPassword` in `~/.gradle/gradle.properties`.

```sh
./gradlew publishToMavenCentral -Pversion=X.Y.Z
```

This uploads only. Check the upload under Deployments on
central.sonatype.com, then click Publish.

## CI secrets

The `Publish` workflow needs these repository secrets:
`MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY` (the
armored private key, line breaks kept), `SIGNING_KEY_PASSWORD`.
