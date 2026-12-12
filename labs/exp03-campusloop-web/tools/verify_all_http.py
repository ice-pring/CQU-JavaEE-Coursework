"""对同一WAR运行全部隔离HTTP验收，汇总检查与构建摘要。"""
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
import hashlib
import json
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
SUITES = [
    ('pages', 'verify_pages_http.py', 'http-verification.json'),
    ('member', 'verify_member_http.py', 'member-http-verification.json'),
    ('governance', 'verify_governance_http.py', 'governance-http-verification.json'),
    ('reliability', 'verify_reliability_http.py', 'reliability-http-verification.json'),
    ('exports', 'verify_export_http.py', 'export-http-verification.json'),
    ('gallery', 'verify_gallery_http.py', 'gallery-http-verification.json'),
    ('conversations', 'verify_conversation_http.py', 'conversation-http-verification.json'),
    ('campus', 'verify_campus_http.py', 'campus-http-verification.json'),
    ('auth', 'verify_auth_http.py', 'auth-http-verification.json'),
]


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run_suite(suite):
    name, script, report = suite
    log = ROOT / 'build' / ('acceptance-' + name + '.log')
    with log.open('wb') as stream:
        process = subprocess.run([sys.executable, '-X', 'utf8', str(ROOT / 'tools' / script)],
                                 cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT, timeout=300,
                                 creationflags=subprocess.CREATE_NO_WINDOW if hasattr(subprocess, 'CREATE_NO_WINDOW') else 0)
    if process.returncode:
        raise RuntimeError(name + '失败，日志：' + str(log))
    result = json.loads((ROOT / 'build' / report).read_text(encoding='utf-8'))
    checks = result['checks']
    passed = sum(bool(check['passed']) for check in checks)
    if passed != len(checks) or result['passed'] != passed:
        raise RuntimeError(name + '检查计数不一致')
    print(f'{name}: {passed}/{len(checks)}', flush=True)
    return {'name': name, 'passed': passed, 'total': len(checks), 'report': 'build/' + report}


def main():
    war = ROOT / 'target/campusloop-web.war'
    before = digest(war)
    results, failures = [], []
    # 每组使用自己的Tomcat与数据库，限制并行数以控制本机资源占用。
    with ThreadPoolExecutor(max_workers=3) as pool:
        tasks = {pool.submit(run_suite, suite): suite[0] for suite in SUITES}
        for future in as_completed(tasks):
            try:
                results.append(future.result())
            except Exception as error:
                failures.append({'suite': tasks[future], 'error': str(error)})
                print(str(error), flush=True)
    if digest(war) != before:
        raise RuntimeError('验收期间WAR发生变化，请对固定构建重新执行。')
    result = {'warSha256': before, 'passed': sum(row['passed'] for row in results),
              'total': sum(row['total'] for row in results), 'suites': sorted(results, key=lambda row: row['name']),
              'failures': failures}
    (ROOT / 'build/campus-http-suite-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
    if failures:
        raise SystemExit(1)
    print('全部HTTP检查通过：' + str(result['passed']) + '项', flush=True)


if __name__ == '__main__':
    main()
