#!/usr/bin/env python3
"""Build a locally signed quib27 APK. Credentials and signing keys stay outside Git."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parent
CACHED = Path.home() / '.local/share/quib27-build'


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
        signing = Path.home() / '.config/quib27/android-signing'
        signing.mkdir(parents=True, exist_ok=True, mode=0o700)
        signing.chmod(0o700)
        config_path, key_path = signing / 'signing.json', signing / 'quib27-release.jks'
        if config_path.exists():
            config = json.loads(config_path.read_text())
            if not key_path.is_file():
                raise SystemExit('The saved signing key is missing. Restore it before building an update.')
        else:
            if key_path.exists():
                raise SystemExit('The signing key exists but its local password configuration is missing. Restore that configuration; the key will not be overwritten.')
            config = {'password': secrets.token_urlsafe(40)}
            signing_env = {**env, 'QUIB27_SIGNING_PASSWORD': config['password']}
            subprocess.run([str(java / 'bin' / ('keytool.exe' if os.name == 'nt' else 'keytool')),
                '-genkeypair', '-keystore', str(key_path), '-storetype', 'PKCS12', '-alias', 'quib27',
                '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10000',
                '-dname', 'CN=quib27, O=quib27, C=IN', '-storepass:env', 'QUIB27_SIGNING_PASSWORD',
                '-keypass:env', 'QUIB27_SIGNING_PASSWORD'], check=True, env=signing_env)
            fd = os.open(config_path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            with os.fdopen(fd, 'w') as file:
                json.dump(config, file)
            key_path.chmod(0o600)
        env.update(QUIB27_SIGNING_STORE=str(key_path), QUIB27_SIGNING_PASSWORD=config['password'])

    if not args.skip_tests:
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
    subprocess.run([str(signer), 'verify', '--verbose', str(apk)], env=env, check=True)
    metadata = json.loads(apk.with_name('output-metadata.json').read_text())
    version = metadata['elements'][0]['versionName']
    if not isinstance(version, str) or not version or any(c not in '0123456789.-abcdefghijklmnopqrstuvwxyz' for c in version):
        raise SystemExit('The APK has an invalid version name.')
    output = ROOT / 'dist' / f'quib27-android-{version}{("-debug" if args.debug else "")}.apk'
    output.parent.mkdir(exist_ok=True)
    shutil.copy2(apk, output)
    digest = hashlib.file_digest(output.open('rb'), 'sha256').hexdigest()
    output.with_suffix('.apk.sha256').write_text(f'{digest}  {output.name}\n')
    print(f'Built {output}')
    print(f'SHA-256: {digest}')


if __name__ == '__main__':
    main()
