"""汇总真实测试、容量和实机证据，供后续报告核对最终数字与版本。"""
from datetime import datetime
from pathlib import Path
import hashlib
import json
import re
import socket
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def read(name):
    return json.loads((ROOT / name).read_text(encoding='utf-8-sig'))


def main():
    suites = []
    for path in sorted((ROOT / 'target/surefire-reports').glob('TEST-*.xml')):
        attrs = ET.parse(path).getroot().attrib
        suites.append({'name': attrs['name'], **{key: int(attrs.get(key, 0)) for key in ['tests', 'failures', 'errors', 'skipped']}})
    junit = {key: sum(row[key] for row in suites) for key in ['tests', 'failures', 'errors', 'skipped']}
    http = {}
    for label, filename in [('pages', 'http-verification.json'), ('member', 'member-http-verification.json'), ('governance', 'governance-http-verification.json'), ('reliability', 'reliability-http-verification.json'), ('export', 'export-http-verification.json'), ('gallery', 'gallery-http-verification.json'), ('conversation', 'conversation-http-verification.json')]:
        evidence = read('build/' + filename)
        assert evidence['passed'] == evidence['total'] and all(row['passed'] for row in evidence['checks'])
        http[label] = {key: evidence[key] for key in ['passed', 'total']}
        http[label]['file'] = 'build/' + filename
    war_hash = hashlib.sha256((ROOT / 'target/campusloop-web.war').read_bytes()).hexdigest()
    capacity = read('build/capacity-measurement.json')
    assert capacity['passed'] and capacity['environment']['war_sha256'] == war_hash
    assert capacity['consistency']['errors'] == 0
    responsive = read('build/preview/m3c2/responsive-checks.json')
    assert all(row['width'] == row['scrollWidth'] for row in responsive)
    assert all(row['composerBottom'] <= row['navigationTop'] for row in responsive if row['page'] == 'conversation')
    # 图标引用按模板静态名称核对，动态名称继续由真实页面检查覆盖。
    symbols = {item.attrib['id'] for item in ET.parse(ROOT / 'src/main/webapp/assets/icons/symbols.svg').getroot()}
    icons = set()
    for path in (ROOT / 'src/main/webapp/WEB-INF').rglob('*'):
        if path.suffix in ('.jsp', '.jspf', '.tag'):
            icons.update(re.findall(r'<u:icon name="([a-z0-9_]+)"', path.read_text(encoding='utf-8')))
    assert icons <= symbols, '缺少本地图标：' + str(icons - symbols)
    assert junit['tests'] > 0 and junit['failures'] + junit['errors'] + junit['skipped'] == 0
    cleanroom = read('build/m3c2-cleanroom-verification.json')
    assert cleanroom['http']['passed'] == cleanroom['http']['total']
    with socket.socket() as probe:
        cleanroom['testServiceStopped'] = probe.connect_ex(('127.0.0.1', 8093)) != 0
    assert cleanroom['testServiceStopped']
    def classes(directory):
        return {str(path.relative_to(directory)): hashlib.sha256(path.read_bytes()).hexdigest()
                for path in directory.rglob('*.class')}
    main_classes = classes(ROOT / 'target/classes')
    assert main_classes and main_classes == classes(Path(cleanroom['checkout']) / 'target/classes')
    cleanroom['identicalProductionClasses'] = len(main_classes)
    result = {'milestone': 'M3C2', 'productionJava': len(list((ROOT / 'src/main/java').rglob('*.java'))),
              'jspPages': len(list((ROOT / 'src/main/webapp').rglob('*.jsp'))), 'junit': junit, 'testSuites': suites,
              'http': http, 'httpTotal': sum(row['total'] for row in http.values()), 'warSha256': war_hash,
              'browser': read('build/preview/m3c2/live-conversation-route.json'), 'responsive': responsive,
              'localStaticIconNames': len(icons), 'capacity': {'operations': sum(row['requests'] for row in capacity['scenarios']),
                  'unexpected': sum(row['unexpected'] for row in capacity['scenarios']), 'consistency': capacity['consistency'], 'file': 'build/capacity-measurement.json'},
              'cleanroom': cleanroom, 'verifiedAt': datetime.now().astimezone().isoformat()}
    checkpoint = ROOT / 'build/m3c2-checkpoint.json'
    if checkpoint.is_file(): result['sourceCheckpoint'] = read('build/m3c2-checkpoint.json')
    output = json.dumps(result, ensure_ascii=False, indent=2)
    for name in ['M3C2-verification.json', 'verification.json']:
        (ROOT / 'build/preview' / name).write_text(output, encoding='utf-8')
    print(json.dumps({key: result[key] for key in ['milestone', 'productionJava', 'jspPages', 'junit', 'httpTotal', 'warSha256', 'capacity']}, ensure_ascii=False))


if __name__ == '__main__':
    main()
