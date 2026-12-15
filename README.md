# sdk-ci-actions

Shared GitHub Actions and scripts for MoEngage SDK repositories.

Everything here is safe to use from public repositories: no action needs a stored secret or
a personal access token, and none writes to GitHub.

## Actions

| Action | What it does |
|---|---|
| [`npm-publish`](actions/npm-publish/action.yml) | Publishes the npm packages listed in a JSON file, skipping versions already on npm. Uses npm trusted publishing (OIDC). |

## Usage

Check this repository out next to your code, pinned to a tag or commit, and use the actions by
path:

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
