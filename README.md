# sdk-ci-actions

Shared GitHub Actions and scripts for MoEngage SDK repositories.

Everything here is safe to use from public repositories: no action needs a stored secret or
a personal access token, and none writes to GitHub.

## Actions

| Action | What it does |
|---|---|
| [`npm-publish`](actions/npm-publish/action.yml) | Publishes the npm packages listed in a JSON file, skipping versions already on npm. Uses npm trusted publishing (OIDC). |
| [`action-setup`](actions/action-setup/action.yml) | Sets the git user name and email. |
| [`android-repository-setup`](actions/android-repository-setup/action.yml) | `action-setup`, plus JDK 21 and the Gradle cache. |
| [`ios-action-setup`](actions/ios-action-setup/action.yml) | Ruby, git user, and optionally Xcode, CocoaPods and tuist. |
| [`flutter-repository-setup`](actions/flutter-repository-setup/action.yml) | `android-repository-setup`, `ios-action-setup` on macOS, Flutter and melos. |

## Scripts

| Script | What it does |
|---|---|
| [`scripts/ios/validate_changelog.rb`](scripts/ios/validate_changelog.rb) | Fails if a package changed since its last tag has no unreleased CHANGELOG entry. Run from the package root. |
| [`scripts/ios/build_swift_package.rb`](scripts/ios/build_swift_package.rb) | Builds the Swift package for the iOS (and tvOS, if supported) simulator. Run from the package root. |

They are copies of `scripts/release/ios/` in sdk-automation-scripts, used by the iOS partner and plugin PR checks; `common.rb` is their shared helper. They read only the local checkout.

## Usage

Check this repository out next to your code at the path `sdk-ci-actions`, pinned to a tag or
commit, and use the actions by path. Actions that use other actions here find them through that
path, so keep it.

```yaml
permissions:
  id-token: write # npm trusted publishing
  contents: read

steps:
  - uses: actions/checkout@v7
    with:
      path: source
      persist-credentials: false
  - uses: actions/checkout@v7
    with:
      repository: moengage/sdk-ci-actions
      ref: <tag or commit>
      path: sdk-ci-actions
      persist-credentials: false
  - uses: ./sdk-ci-actions/actions/npm-publish
    with:
      working-directory: source
      packages-file: release/releasing-plugins.json
```
