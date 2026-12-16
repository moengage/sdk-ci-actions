#!/usr/bin/env node
// Publishes the npm packages listed in a JSON file to npm.
//
// The list file is a JSON array of package folders, relative to the current directory, e.g.
//   ["sdk/core", "sdk/cards"]
// Its path comes from the PACKAGES_FILE environment variable (default:
// release/releasing-plugins.json).
//
// A version already on npm is skipped, so a failed run can simply be re-run. Each package is
// installed and built (`npm run build`) before it's published. This script only reads the
// repository and runs npm: it needs no GitHub token.
//
// Why JavaScript, when the other release scripts are Kotlin: this runs in a job that can publish
// to npm (id-token: write), so it should load no code beyond what the job already has. Node is
// already installed (and pinned) for npm, and reads JSON natively. A Kotlin script would need
// the Kotlin runtime from the runner image (unpinned) and would download org.json from Maven
// Central on every run, unverified, with publish rights.

const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const packagesFile = process.env.PACKAGES_FILE || path.join('release', 'releasing-plugins.json');

function readJson(file) {
  return JSON.parse(fs.readFileSync(file, 'utf8'));
}

function npm(args, cwd) {
  execFileSync('npm', args, { cwd, stdio: 'inherit' });
}

// `npm view` prints the version only when it exists; a missing version exits non-zero (E404).
function isPublished(name, version) {
  try {
    const out = execFileSync('npm', ['view', `${name}@${version}`, 'version'], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore'],
    });
    return out.trim() === version;
  } catch {
    return false;
  }
}

const packages = readJson(packagesFile);
if (!Array.isArray(packages) || packages.length === 0) {
  console.log(`No packages listed in ${packagesFile}, exiting.`);
  process.exit(0);
}

for (const packagePath of packages) {
  const { name, version } = readJson(path.join(packagePath, 'package.json'));
  if (isPublished(name, version)) {
    console.log(`::notice::Skipping ${name}@${version}, already on npm`);
    continue;
  }
  console.log(`::group::Publishing ${name}@${version} from ${packagePath}`);
  npm(['install'], packagePath);
  npm(['run', 'build'], packagePath);
  npm(['publish', '--access', 'public'], packagePath);
  console.log('::endgroup::');
}
