"""Warm only the SDKs exercised by this suite. Never accept a mirror without the pinned SHA-512."""
from pathlib import Path
import hashlib
import subprocess


SDKS = {
    '9-robolectric-4913185-2-i7': '24687b9ea919eb20f5e27e47274f2aa711e98eb332d4769d34044a3b4952a71393831d0a3f61ba726dc8fe220673a76138c11a0716f304999e5b029146fe88eb',
    '11-robolectric-6757853-i7': '686c3d5faf7772795fc28f356baf9a92dcd89dedc2f7a16720ce4eb8d7b5ee5932500c623c3028355cc13a14c855210bcba796180681a01b0a7f2a276eb5303d',
    '15-robolectric-13954326-i7': '5fc64ffccf4788154162686b3966ddd63abea8326542c465e2a7f0129fc92770d0e1e8ddcfabd7f1500e491ec02e3b4104b9e51b61fccd9cf08006c9dc02987c',
    '16-robolectric-13921718-i7': '0576318b89abb0a1c9a760a61bb68ccd2d509b33164b8265d6b1fb587a4b7629e1e805b6c7f8fbefab94fc03c8db8100b1d4856a32728803c242d2677aa7ec76',
}


def matches(path, digest):
    if not path.is_file():
        return False
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha512').hexdigest() == digest


def warm(root):
    for version, digest in SDKS.items():
        relative = f'org/robolectric/android-all-instrumented/{version}/android-all-instrumented-{version}.jar'
        jar = root / relative
        if matches(jar, digest):
            print('Verified local runtime:', version)
            continue
        jar.parent.mkdir(exist_ok=True, parents=True)
        temp = jar.with_suffix('.download')
        for server in ('repo.maven.apache.org/maven2', 'maven-central.storage-download.googleapis.com/maven2', 'repo1.maven.org/maven2'):
            result = subprocess.run(['curl', '--proto', '=https', '--proto-redir', '=https', '-fsSL',
                                     '--retry', '1', '--retry-max-time', '25', '--max-time', '100',
                                     '-o', str(temp), f'https://{server}/{relative}'])
            if result.returncode == 0 and matches(temp, digest):
                temp.replace(jar)
                print('Verified runtime:', version, server)
                break
        else:
            raise RuntimeError(f'Unable to verify Android runtime {version}')


if __name__ == '__main__':
    warm(Path.home() / '.m2/repository')
