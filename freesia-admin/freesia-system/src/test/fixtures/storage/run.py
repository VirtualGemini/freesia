"""Run RemoteStorageIT with throwaway loopback services. See the development spec for prerequisites."""

import logging
import os
from pathlib import Path
import secrets
import socket
import subprocess as sp
import tempfile
import threading
import time
from contextlib import ExitStack

from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import DTPHandler, FTPHandler
from pyftpdlib.servers import FTPServer

HERE = Path(__file__).resolve().parent
HOST = '127.0.0.1'


class Faults(FTPHandler):
    auth_failed_timeout = 0.15
    authorizer = DummyAuthorizer()

    def ftp_STOR(self, path, mode='w'):
        if '/reject/' in path:
            return self.respond('550 Write denied')
        if '/interrupt/' in path:
            return self.close()
        return super().ftp_STOR(path, mode)

    def ftp_RETR(self, path):
        if '/corrupt/' in path or '/bothfail/' in path:
            # Probe payload only; keep the original length to exercise byte verification.
            with open(path, 'r+b') as target:
                target.write(b'X')
        return super().ftp_RETR(path)

    def ftp_DELE(self, path):
        if '/denydelete/' in path or '/bothfail/' in path:
            return self.respond('550 Cannot remove')
        return super().ftp_DELE(path)


class BlockedData(DTPHandler):
    def enable_receiving(self, type, cmd):
        super().enable_receiving(type, cmd)
        self.del_channel()  # Keep the connection open without draining the write.
        self.ioloop.call_later(35, self.close)


class Stalled(Faults):
    dtp_handler = BlockedData


def start_ftp(root, stack):
    home = root / 'ftp'
    home.mkdir()
    Faults.authorizer.add_user('fixture', (root / 'ftp-test').read_text(), str(home), perm='elradfmwMT')
    servers = []
    for name, handler in [('ftp', Faults), ('stall', Stalled)]:
        server = FTPServer((HOST, 0), handler)
        servers.append(server)
        (root / (name + '-port')).write_text(str(server.socket.getsockname()[1]))
    # Stop the shared polling thread before closing its descriptors.
    stop = threading.Event()

    def serve():
        while not stop.is_set():
            servers[0].serve_forever(timeout=0.1, blocking=False, handle_exit=False)

    thread = threading.Thread(target=serve)
    thread.start()
    stack.callback(servers[0].close_all)
    stack.callback(thread.join)
    stack.callback(stop.set)


def start_sftp(root, stack):
    for key in ['host_key', 'other_key']:
        sp.run(['ssh-keygen', '-q', '-t', 'ed25519', '-N', '', '-f', root / key], check=True)
    image = sp.check_output(['docker', 'build', '-q', HERE], text=True).strip()
    for name, options in [('sftp', ''), ('no-remove', '-P remove')]:
        container = sp.check_output([
            'docker', 'run', '-d', '-p', HOST + '::22', '-e', 'SFTP_OPTIONS=' + options,
            '-v', f'{root}/host_key:/fixture-key:ro', '-v', f'{root}/sftp-test:/fixture-pass:ro', image,
        ], text=True).strip()
        stack.callback(sp.run, ['docker', 'rm', '-fv', container], stdout=sp.DEVNULL, check=True)
        port = sp.check_output(['docker', 'port', container, '22/tcp'], text=True).strip().split(':')[-1]
        (root / (name + '-port')).write_text(port)


def start_minio(root, stack):
    with socket.socket() as sock:
        sock.bind((HOST, 0))
        port = sock.getsockname()[1]
    env = dict(os.environ, MINIO_BROWSER='off', MINIO_ROOT_USER='fixtureS3',
               MINIO_ROOT_PASSWORD=(root / 'minio-test').read_text())
    server = sp.Popen(['minio', 'server', '--quiet', '--address', f'{HOST}:{port}', root / 'objects'], env=env)
    stack.callback(server.wait)
    stack.callback(server.terminate)
    (root / 'minio-port').write_text(str(port))
    for _ in range(100):
        if server.poll() is not None:
            raise RuntimeError('MinIO exited before startup')
        try:
            with socket.create_connection((HOST, port), timeout=1):
                return
        except OSError:
            time.sleep(0.1)
    raise TimeoutError('MinIO startup')


if __name__ == '__main__':
    os.umask(0o077)
    logging.basicConfig(level=logging.WARNING)
    with tempfile.TemporaryDirectory() as folder, ExitStack() as cleanup:
        root = Path(folder).resolve()
        for service in ['ftp', 'sftp', 'minio']:
            (root / (service + '-test')).write_text(secrets.token_hex(20))
        start_sftp(root, cleanup)
        start_minio(root, cleanup)
        start_ftp(root, cleanup)
        sp.run(['mvn', '-B', '-pl', 'freesia-system', '-am', '-Dsurefire.failIfNoSpecifiedTests=false',
                '-Dtest=RemoteStorageIT', 'test'], cwd=HERE.parents[4], check=True,
               env=dict(os.environ, FREESIA_STORAGE_FIXTURES=str(root)))
