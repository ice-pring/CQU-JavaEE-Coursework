"""隔离启动真实Tomcat：使用临时数据库、临时端口和独立进程，退出时正常关闭。"""
from contextlib import contextmanager
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.request import build_opener, ProxyHandler
import shutil
import socket
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[1]


def free_port():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return probe.getsockname()[1]


@contextmanager
def server(demo=True, prepared_data=None, threads=32):
    tomcat = ROOT / '.tools/apache-tomcat-10.1.61'
    java = shutil.which('java')
    if not java or not (ROOT / 'target/campusloop-web.war').is_file():
        raise RuntimeError('请先使用JDK17执行Maven package。')
    with TemporaryDirectory(prefix='campusloop-http-') as temporary:
        base = Path(temporary)
        for name in ['conf', 'logs', 'temp', 'webapps', 'work', 'data']:
            (base / name).mkdir()
        if prepared_data is not None:
            shutil.copytree(prepared_data, base / 'data', dirs_exist_ok=True)
        for name in ['web.xml', 'logging.properties']:
            shutil.copyfile(tomcat / 'conf' / name, base / 'conf' / name)
        shutil.copyfile(ROOT / 'target/campusloop-web.war', base / 'webapps/ROOT.war')
        port, shutdown = free_port(), free_port()
        while shutdown == port:
            shutdown = free_port()
        token = uuid.uuid4().hex
        (base / 'conf/server.xml').write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<Server port="{shutdown}" address="127.0.0.1" shutdown="{token}"><Service name="Test">
<Connector address="127.0.0.1" port="{port}" protocol="HTTP/1.1" connectionTimeout="15000" maxThreads="{int(threads)}" maxConnections="256" acceptCount="64" URIEncoding="UTF-8"/>
<Engine name="Test" defaultHost="localhost"><Host name="localhost" appBase="webapps" unpackWARs="true" autoDeploy="false" deployOnStartup="true"/></Engine>
</Service></Server>''', encoding='utf-8')
        (base / 'conf/context.xml').write_text('<Context><CookieProcessor className="org.apache.tomcat.util.http.Rfc6265CookieProcessor" sameSiteCookies="lax"/></Context>', encoding='utf-8')
        arguments = [java, '-Xms128m', '-Xmx768m', '-Dfile.encoding=UTF-8', '-Djava.awt.headless=true', f'-Dcatalina.home={tomcat}',
                     f'-Dcatalina.base={base}', f'-Djava.io.tmpdir={base / "temp"}', f'-Dcampusloop.data={base / "data"}',
                     f'-Dcampusloop.demo={str(demo).lower()}', '-Djava.util.logging.manager=org.apache.juli.ClassLoaderLogManager',
                     f'-Djava.util.logging.config.file={base / "conf/logging.properties"}', '-cp',
                     str(tomcat / 'bin/bootstrap.jar') + ';' + str(tomcat / 'bin/tomcat-juli.jar'),
                     'org.apache.catalina.startup.Bootstrap', 'start']
        url = f'http://127.0.0.1:{port}'
        with (base / 'logs/process.log').open('wb') as log:
            process = subprocess.Popen(arguments, stdout=log, stderr=log, cwd=ROOT,
                                       creationflags=subprocess.CREATE_NO_WINDOW if hasattr(subprocess, 'CREATE_NO_WINDOW') else 0)
            failed = False
            try:
                client = build_opener(ProxyHandler({}))
                deadline = time.monotonic() + 90
                while time.monotonic() < deadline and process.poll() is None:
                    try:
                        with client.open(url + '/market', timeout=2) as response:
                            if response.status == 200:
                                break
                    except OSError:
                        time.sleep(0.2)
                else:
                    # 临时目录关闭前保留容器日志，便于区分慢启动、部署异常和页面编译错误。
                    diagnostics = '\n'.join(path.name + '\n' + path.read_text(encoding='utf-8', errors='replace')
                                            for path in sorted((base / 'logs').glob('*.log')))
                    (ROOT / 'build/http-server-failure.log').write_text(diagnostics, encoding='utf-8')
                    raise RuntimeError('测试Tomcat启动失败，完整日志已保存到build/http-server-failure.log：' + diagnostics[-6000:])
                yield {'url': url, 'data': base / 'data', 'pid': process.pid}
            except BaseException:
                failed = True
                raise
            finally:
                if process.poll() is None:
                    try:
                        with socket.create_connection(('127.0.0.1', shutdown), timeout=2) as channel:
                            channel.sendall(token.encode())
                        process.wait(timeout=15)
                    except (OSError, subprocess.TimeoutExpired):
                        process.terminate()
                        process.wait(timeout=10)
                if failed:
                    diagnostics = '\n'.join(path.name + '\n' + path.read_text(encoding='utf-8', errors='replace') for path in sorted((base / 'logs').glob('*.log')))
                    (ROOT / f'build/http-server-failure-{port}.log').write_text(diagnostics, encoding='utf-8')
