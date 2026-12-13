#!/usr/bin/env python3
"""Verify source provenance before any build or signing; no credentials in output."""
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
os.chdir(ROOT)
def git(*args):
    p = subprocess.run(['git', *args], text=True, capture_output=True)
    if p.returncode:
        raise SystemExit('Source verification failed: git ' + args[0])
    return p.stdout.strip()
def ok(*args):
    return subprocess.run(['git', *args], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0
def require(value, message):
    if not value:
        raise SystemExit('Source verification failed: ' + message)
def repository(remote):
    if remote.startswith('git@github.com:'):
        path = remote.split(':', 1)[1]
    else:
        u = urlsplit(remote)
        require(u.hostname == 'github.com', 'wrong Git host')
        path = u.path
    return path.strip('/').removesuffix('.git').lower()

m = json.loads((ROOT / 'hn-release-source.json').read_text())
head = git('rev-parse', 'HEAD')
branch = os.environ.get('CM_BRANCH') or os.environ.get('GITHUB_REF_NAME') or git('symbolic-ref', '--short', 'HEAD')
require(branch == m['branch'], 'wrong canonical branch')
require(repository(git('remote', 'get-url', 'origin')) == m['repository'].lower(), 'wrong GitHub repository/account')
for key in ('CM_COMMIT', 'GITHUB_SHA'):
    value = os.environ.get(key)
    if value:
        require(value.lower() == head, 'checkout differs from ' + key)
base = m['baseCommit']
if not ok('merge-base', '--is-ancestor', base, head) and git('rev-parse', '--is-shallow-repository') == 'true':
    subprocess.run(['git', 'fetch', '--no-tags', '--deepen=64', 'origin', branch], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
require(ok('merge-base', '--is-ancestor', base, head), 'missing R105 ancestry or incomplete history')
require(ok('diff', '--quiet', 'HEAD', '--'), 'tracked source changed locally')
for name in m['requiredFiles']:
    require((ROOT / name).is_file() and ok('ls-files', '--error-unmatch', name), 'missing tracked feature file: ' + name)
source = (ROOT / m['versionFile']).read_text()
if m['component'] == 'manager-ios':
    match = re.search(r"(?m)^\s*MARKETING_VERSION:\s*['\"]?([^'\"\s]+)", source)
elif m['component'] == 'manager-android':
    match = re.search(r'(?m)^\s*versionName\s*=\s*"([^"]+)"', source)
    code = re.search(r"(?m)^\s*versionCode\s*=\s*(\d+)", source)
    require(code and int(code.group(1)) == m['versionCode'], 'wrong Android versionCode')
else:
    match = re.search(r'(?m)^version:\s*(\S+)', source)
require(match and match.group(1) == m['version'], 'wrong application version')
proof = {k: m[k] for k in ('release', 'component', 'repository', 'branch', 'baseCommit', 'version')}
proof.update(sourceCommit=head, sourceVerified=True, buildVerified=False,
             note='Source provenance only. Build, signing and device QA are separate gates.')
(ROOT / 'hn-build-source.json').write_text(json.dumps(proof, indent=2) + '\n')
print(json.dumps(proof, indent=2))
