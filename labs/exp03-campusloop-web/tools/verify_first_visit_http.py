"""清空容器工作目录后的首访验收：记录耗时，并验证WAR已携带全部页面类。"""
from pathlib import Path
import hashlib
import json
import time
import xml.etree.ElementTree as ET
import zipfile
import verify_http as h
from http_test_server import server

ROOT = Path(__file__).resolve().parents[1]
NS = {'j': 'https://jakarta.ee/xml/ns/jakartaee'}
ROUTES = [('/favorites', '收藏的好物'), ('/orders', '好物交接，进度在这里。'),
          ('/mine', '每件闲置，都有下一站。'), ('/account', '苏晴')]


def artifact_checks():
    views = {('/' + path.relative_to(ROOT / 'src/main/webapp').as_posix())
             for path in (ROOT / 'src/main/webapp/WEB-INF/views').glob('*.jsp')}
    with zipfile.ZipFile(ROOT / 'target/campusloop-web.war') as package:
        names = set(package.namelist())
        descriptor = ET.fromstring(package.read('WEB-INF/web.xml'))
        servlets = {item.findtext('j:servlet-name', namespaces=NS): item.findtext('j:servlet-class', namespaces=NS)
                    for item in descriptor.findall('j:servlet', NS)}
        mappings = {item.findtext('j:url-pattern', namespaces=NS): item.findtext('j:servlet-name', namespaces=NS)
                    for item in descriptor.findall('j:servlet-mapping', NS)}
        h.check('所有JSP都映射到预编译页面类', views.issubset(mappings) and all(
            'WEB-INF/classes/' + servlets[mappings[path]].replace('.', '/') + '.class' in names for path in views))
        h.check('自定义图标与商品卡片标签已编译', all(
            any(name.endswith('/' + tag + '_tag.class') for name in names) for tag in ['icon', 'card']))
        h.check('生成的页面映射无重复', len(descriptor.findall('j:servlet', NS)) == len(servlets))
        h.check('构建工具库与生成Java源码留在构建目录', not any(
            name.startswith('WEB-INF/lib/tomcat-') or
            (name.startswith('WEB-INF/classes/org/apache/jsp/') and name.endswith('.java')) for name in names))
    return len(views)


def main():
    h.RESULTS.clear()
    view_count = artifact_checks()
    rows = []
    # 测试服务器每次创建空work目录，排除上次运行留下的JSP编译缓存。
    with server() as environment:
        h.BASE = environment['url']
        work = environment['data'].parent / 'work'
        user = h.client()
        h.login(user, 'suqing')
        for path, marker in ROUTES:
            row = {'path': path}
            for label in ['firstMs', 'repeatMs']:
                started = time.perf_counter()
                code, text, _ = h.request(user, path)
                row[label] = round((time.perf_counter() - started) * 1000, 1)
                h.check(path + ' ' + label + '正确渲染', code == 200 and marker in text)
            rows.append(row)
            print(json.dumps(row, ensure_ascii=False), flush=True)
        h.check('内部页面保留WEB-INF直接访问保护', h.request(user, '/WEB-INF/views/account.jsp')[0] == 404)
        h.check('预编译后仍要求校园登录', '欢迎回来，同学' in h.request(h.client(), '/account')[1])
        generated = sorted(str(path.relative_to(work)) for path in work.rglob('*')
                           if path.suffix in {'.java', '.class'} and 'org/apache/jsp' in path.as_posix())
        h.check('登录及页面首访均未触发运行期JSP编译', not generated)
    # 耗时用于前后对照；验收依据预编译覆盖与运行期无编译，避免本机负载造成误报。
    result = {'warSha256': hashlib.sha256((ROOT / 'target/campusloop-web.war').read_bytes()).hexdigest(),
              'mode': 'fresh Tomcat work directory, student login before measurement',
              'precompiledViews': view_count, 'runtimeGeneratedPages': generated,
              'measurements': rows, 'passed': len(h.RESULTS), 'checks': h.RESULTS}
    (ROOT / 'build/first-visit-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'页面首访检查通过：{len(h.RESULTS)}项；预编译{view_count}个页面。')


if __name__ == '__main__':
    main()
