#!/usr/bin/env python3
"""Build a locally signed quib27 APK. Credentials and signing keys stay outside Git."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parent
CACHED = Path.home() / '.local/share/quib27-build'
SIGNING_CERTIFICATE = ROOT / 'android/release-certificate.sha256'


def release_fingerprint():
    try:
        fingerprint = SIGNING_CERTIFICATE.read_text().strip().lower()
    except OSError:
        raise SystemExit('The Quib27 release certificate fingerprint is missing.') from None
    if not re.fullmatch(r'[0-9a-f]{64}', fingerprint):
        raise SystemExit('The Quib27 release certificate fingerprint is invalid.')
    return fingerprint


def configure_signing(environment, java, *, home=None):
    """Use the existing publisher identity, supplied by CI or local private files."""
    env = environment.copy()
    supplied_store = env.get('QUIB27_SIGNING_STORE', '')
    supplied_password = env.get('QUIB27_SIGNING_PASSWORD', '')
    if bool(supplied_store) != bool(supplied_password):
        raise SystemExit('Supply both QUIB27_SIGNING_STORE and QUIB27_SIGNING_PASSWORD.')
    if supplied_store:
        key_path = Path(supplied_store).expanduser().resolve()
        password = supplied_password
    else:
        signing = (home or Path.home()) / '.config/quib27/android-signing'
        key_path, config_path = signing / 'quib27-release.jks', signing / 'signing.json'
        if not key_path.is_file() or not config_path.is_file():
            raise SystemExit('Use GitHub Actions → Android APK for a signed build. '
                             'Local release builds need the existing private signing files; '
                             'a replacement key will not be generated.')
        try:
            password = json.loads(config_path.read_text())['password']
        except (OSError, ValueError, KeyError, TypeError):
            raise SystemExit('The local signing configuration is invalid. Use GitHub Actions → Android APK.') from None
        if not isinstance(password, str) or not password:
            raise SystemExit('The local signing configuration needs a nonempty password.')
    if not key_path.is_file():
        raise SystemExit('The configured release keystore does not exist.')
    env.update(QUIB27_SIGNING_STORE=str(key_path), QUIB27_SIGNING_PASSWORD=password)
    keytool = java / 'bin' / ('keytool.exe' if os.name == 'nt' else 'keytool')
    exported = subprocess.run([str(keytool), '-exportcert', '-keystore', str(key_path),
                               '-alias', 'quib27', '-storepass:env', 'QUIB27_SIGNING_PASSWORD'],
                              env=env, capture_output=True, check=False)
    if exported.returncode or not exported.stdout:
        raise SystemExit('Could not unlock the release keystore. Check its password and quib27 alias.')
    if hashlib.sha256(exported.stdout).hexdigest() != release_fingerprint():
        raise SystemExit('This key does not match the existing Quib27 release certificate. '
                         'Use GitHub Actions → Android APK or the original signing key.')
    return env


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--debug', action='store_true', help='Build an emulator/debug APK instead of the signed release.')
    parser.add_argument('--skip-tests', action='store_true', help='Skip checks already completed for this source revision.')
    args = parser.parse_args()
    env = os.environ.copy()
    java = Path(env.get('JAVA_HOME') or CACHED / 'java17')
    sdk = Path(env.get('ANDROID_HOME') or env.get('ANDROID_SDK_ROOT') or
               (CACHED / 'build-sdk' if (CACHED / 'build-sdk').exists() else CACHED / 'android-sdk'))
    node = Path(env.get('QUIB27_NODE') or ROOT / 'agent/runtime' / ('node.exe' if os.name == 'nt' else 'node'))
    if not node.is_file():
        found = shutil.which('node')
        if not found:
            raise SystemExit('Install Node.js 22.19+ and run npm ci in agent/, or run python build_agent.py first.')
        node = Path(found)
    if not (java / 'bin' / ('java.exe' if os.name == 'nt' else 'java')).is_file():
        raise SystemExit('Install JDK 17+ and set JAVA_HOME.')
    if not (sdk / 'platforms/android-36/android.jar').is_file():
        raise SystemExit('Install Android SDK platform 36 and build-tools 35.0.0, then set ANDROID_HOME.')
    env.update(JAVA_HOME=str(java), ANDROID_HOME=str(sdk), QUIB27_NODE=str(node))
    env['PATH'] = str(java / 'bin') + os.pathsep + env['PATH']

    if not args.debug:
        env = configure_signing(env, java)

    if not args.skip_tests:
        subprocess.run([sys.executable, '-B', '-m', 'unittest', 'discover', '-s', 'tests',
                        '-p', 'test_android_build.py', '-v'], cwd=ROOT, env=env, check=True)
        subprocess.run([str(node), '--test', 'agent/selection.test.mjs', 'agent/quality.test.mjs',
                        'agent/meeting.test.mjs', 'agent/android.test.mjs'], cwd=ROOT, env=env, check=True)
    variant = 'Debug' if args.debug else 'Release'
    wrapper = ROOT / 'android' / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
    tasks = [f':app:assemble{variant}']
    if not args.skip_tests:
        tasks += [':app:testDebugUnitTest', ':app:lintRelease']
    subprocess.run([str(wrapper), '--no-daemon', *tasks], cwd=ROOT / 'android', env=env, check=True)
    apk = ROOT / f'android/app/build/outputs/apk/{variant.lower()}/app-{variant.lower()}.apk'
    signer = sdk / 'build-tools/35.0.0' / ('apksigner.bat' if os.name == 'nt' else 'apksigner')
    verified = subprocess.run([str(signer), 'verify', '--verbose', '--print-certs', str(apk)],
                              env=env, check=True, capture_output=True, text=True)
    print(verified.stdout, end='')
    fingerprints = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$',
                              verified.stdout, flags=re.MULTILINE | re.IGNORECASE)
    if len(fingerprints) != 1 or (not args.debug and fingerprints[0].lower() != release_fingerprint()):
        raise SystemExit('The APK does not have the expected signing certificate.')
    metadata = json.loads(apk.with_name('output-metadata.json').read_text())
    version = metadata['elements'][0]['versionName']
    if not isinstance(version, str) or not version or any(c not in '0123456789.-abcdefghijklmnopqrstuvwxyz' for c in version):
        raise SystemExit('The APK has an invalid version name.')
    output = ROOT / 'dist' / f'quib27-android-{version}{("-debug" if args.debug else "")}.apk'
    output.parent.mkdir(exist_ok=True)
    shutil.copy2(apk, output)
    digest = hashlib.file_digest(output.open('rb'), 'sha256').hexdigest()
    output.with_suffix('.apk.sha256').write_text(f'{digest}  {output.name}\n')
    commit = env.get('GITHUB_SHA')
    dirty = None
    try:
        if not commit:
            commit = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()
        dirty = bool(subprocess.check_output(['git', 'status', '--porcelain'], cwd=ROOT, text=True))
    except (OSError, subprocess.CalledProcessError):
        pass
    output.with_suffix('.build.json').write_text(json.dumps({
        'version': version, 'version_code': metadata['elements'][0]['versionCode'],
        'sha256': digest, 'signing_certificate_sha256': fingerprints[0].lower(),
        'source_commit': commit, 'source_dirty': dirty,
    }, indent=2) + '\n')
    print(f'Built {output}')
    print(f'SHA-256: {digest}')


if __name__ == '__main__':
    main()
