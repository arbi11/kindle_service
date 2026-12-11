"""Exercise portable signing with a disposable, real PKCS12 identity."""
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import build_android


class AndroidSigningTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        java_home = Path(os.environ.get('JAVA_HOME') or build_android.CACHED / 'java17')
        keytool_name = 'keytool.exe' if os.name == 'nt' else 'keytool'
        if not (java_home / 'bin' / keytool_name).is_file():
            found = shutil.which(keytool_name)
            if not found:
                raise unittest.SkipTest('JDK keytool is required for signing integration checks')
            java_home = Path(found).resolve().parent.parent
        cls.java = java_home
        cls.fixture = tempfile.TemporaryDirectory()
        cls.root = Path(cls.fixture.name)
        cls.keystore = cls.root / 'fixture.p12'
        cls.password = 'disposable-signing-fixture-27'
        cls.env = dict(os.environ, QUIB27_SIGNING_PASSWORD=cls.password)
        keytool = str(cls.java / 'bin' / keytool_name)
        subprocess.run([keytool, '-genkeypair', '-keystore', str(cls.keystore),
                        '-storetype', 'PKCS12', '-alias', 'quib27', '-keyalg', 'RSA',
                        '-keysize', '2048', '-validity', '1', '-dname', 'CN=Disposable fixture',
                        '-storepass:env', 'QUIB27_SIGNING_PASSWORD',
                        '-keypass:env', 'QUIB27_SIGNING_PASSWORD'],
                       env=cls.env, check=True, capture_output=True)
        certificate = subprocess.check_output([keytool, '-exportcert', '-keystore', str(cls.keystore),
                                               '-alias', 'quib27', '-storepass:env',
                                               'QUIB27_SIGNING_PASSWORD'], env=cls.env, stderr=subprocess.DEVNULL)
        cls.pin = cls.root / 'certificate.sha256'
        cls.pin.write_text(hashlib.sha256(certificate).hexdigest() + '\n')

    @classmethod
    def tearDownClass(cls):
        cls.fixture.cleanup()

    def setUp(self):
        self.workspace = tempfile.TemporaryDirectory()
        self.home = Path(self.workspace.name)
        self.addCleanup(self.workspace.cleanup)
        pin = patch.object(build_android, 'SIGNING_CERTIFICATE', self.pin)
        pin.start()
        self.addCleanup(pin.stop)
        self.environment = {k: v for k, v in os.environ.items()
                            if k not in ('QUIB27_SIGNING_STORE', 'QUIB27_SIGNING_PASSWORD')}

    def external_environment(self):
        return {**self.environment, 'QUIB27_SIGNING_STORE': str(self.keystore),
                'QUIB27_SIGNING_PASSWORD': self.password}

    def configure(self, env):
        return build_android.configure_signing(env, self.java, home=self.home)

    def local_files(self, password=None):
        directory = self.home / '.config/quib27/android-signing'
        directory.mkdir(parents=True)
        shutil.copy2(self.keystore, directory / 'quib27-release.jks')
        (directory / 'signing.json').write_text(json.dumps({'password': password or self.password}))
        return directory

    def test_external_identity_needs_no_local_transfer(self):
        result = self.configure(self.external_environment())
        self.assertEqual(result['QUIB27_SIGNING_STORE'], str(self.keystore))
        self.assertFalse((self.home / '.config').exists())

    def test_external_identity_takes_precedence_over_unrelated_local_files(self):
        directory = self.local_files()
        (directory / 'signing.json').write_text('invalid configuration')
        result = self.configure(self.external_environment())
        self.assertEqual(result['QUIB27_SIGNING_STORE'], str(self.keystore))
        self.assertEqual((directory / 'signing.json').read_text(), 'invalid configuration')

    def test_existing_local_identity_still_works(self):
        directory = self.local_files()
        result = self.configure(self.environment)
        self.assertEqual(result['QUIB27_SIGNING_STORE'], str(directory / 'quib27-release.jks'))

    def test_fresh_computer_does_not_generate_a_replacement_key(self):
        with self.assertRaisesRegex(SystemExit, 'GitHub Actions'):
            self.configure(self.environment)
        self.assertEqual(list(self.home.iterdir()), [])

    def test_partial_external_credentials_are_rejected(self):
        for missing in ('QUIB27_SIGNING_STORE', 'QUIB27_SIGNING_PASSWORD'):
            with self.subTest(missing=missing):
                env = self.external_environment()
                del env[missing]
                with self.assertRaisesRegex(SystemExit, 'both'):
                    self.configure(env)

    def test_wrong_certificate_is_rejected(self):
        wrong_pin = self.home / 'different.sha256'
        wrong_pin.write_text('0' * 64)
        with patch.object(build_android, 'SIGNING_CERTIFICATE', wrong_pin):
            with self.assertRaisesRegex(SystemExit, 'does not match'):
                self.configure(self.external_environment())

    def test_wrong_password_is_not_exposed_in_output(self):
        env = self.external_environment()
        env['QUIB27_SIGNING_PASSWORD'] = 'unusable-private-password-27'
        output = io.StringIO()
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            with self.assertRaisesRegex(SystemExit, 'unlock') as error:
                self.configure(env)
        self.assertNotIn(env['QUIB27_SIGNING_PASSWORD'], output.getvalue() + str(error.exception))

    def test_incomplete_local_copy_is_not_overwritten(self):
        directory = self.local_files()
        (directory / 'signing.json').unlink()
        before = (directory / 'quib27-release.jks').read_bytes()
        with self.assertRaisesRegex(SystemExit, 'existing private signing files'):
            self.configure(self.environment)
        self.assertEqual((directory / 'quib27-release.jks').read_bytes(), before)
        self.assertFalse((directory / 'signing.json').exists())

    def test_missing_external_store_is_rejected(self):
        env = self.external_environment()
        env['QUIB27_SIGNING_STORE'] = str(self.home / 'missing.p12')
        with self.assertRaisesRegex(SystemExit, 'does not exist'):
            self.configure(env)


if __name__ == '__main__':
    unittest.main()
