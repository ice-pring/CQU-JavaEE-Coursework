"""固定数据规模的真实HTTP测量；单机闭环负载，记录每次结果及分位数。"""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlencode
import json
import hashlib
import math
import os
import platform
import re
import shutil
import subprocess
import time
import uuid
import verify_http as http
from http_test_server import server
from verify_governance_http import post

ROOT = Path(__file__).resolve().parents[1]


def run(environment, evidence):
    http.BASE = environment['url']
    clients = []
    for i in range(32):
        client = http.client()
        form = http.request(client, '/login')[1]
        code, body, _ = http.request(client, '/auth', {'action': 'login', 'csrf': http.csrf(form), 'username': str(20249000 + i), 'password': 'Demo123!', 'returnTo': '/market'})
        if code != 200 or '账号菜单' not in body:
            raise AssertionError('容量测量账号登录失败')
        clients.append((client, http.csrf(body)))
    admin = http.client(); http.login(admin, 'admin')
    # 先编译本次使用的JSP；预热单列，测量不计首次页面编译。
    for actor, path in [(clients[0][0], '/market'), (clients[0][0], '/orders'), (admin, '/transactions?id=1'), (admin, '/operations')]:
        if http.request(actor, path)[0] != 200:
            raise AssertionError('预热页面失败 ' + path)

    def request(index, mode, item):
        client, csrf = clients[index % len(clients)]
        start = time.perf_counter()
        try:
            if mode == 'write':
                code, body, _ = http.request(client, '/orders', {'action': 'create', 'listingId': item, 'version': 1, 'csrf': csrf, 'requestKey': str(uuid.uuid4())})
                success = code == 200 and '等待卖家接单' in body
            else:
                code, body, _ = http.request(client, '/market?' + urlencode({'q': '容量样本', 'sort': 'price-low', 'page': 1 + index % 5}))
                success = code == 200 and '闲置集市' in body
            return {'status': code, 'ok': success, 'ms': round((time.perf_counter() - start) * 1000, 3), 'operation': mode, 'item': item}
        except OSError as error:
            return {'status': 'transport', 'ok': False, 'ms': round((time.perf_counter() - start) * 1000, 3), 'operation': mode, 'item': item, 'error': str(error)}

    def record(label, concurrency, results, seconds, expected_conflicts=0):
        durations = sorted(row['ms'] for row in results)
        counts = {str(code): sum(row['status'] == code for row in results) for code in set(row['status'] for row in results)}
        conflicts = sum(row['status'] == 409 for row in results)
        summary = {'scenario': label, 'concurrency': concurrency, 'requests': len(results), 'elapsed_s': round(seconds, 3),
                   'requests_per_s': round(len(results) / seconds, 2), 'p50_ms': durations[math.ceil(len(durations) * .5) - 1],
                   'p95_ms': durations[math.ceil(len(durations) * .95) - 1], 'max_ms': max(durations), 'statuses': counts,
                   'successful': sum(row['ok'] for row in results), 'expected_conflicts': expected_conflicts,
                   'unexpected': sum(not row['ok'] and row['status'] != 409 for row in results) + abs(conflicts - expected_conflicts), 'samples': results}
        evidence.append(summary)
        print(json.dumps({k: v for k, v in summary.items() if k != 'samples'}, ensure_ascii=False), flush=True)
        if summary['unexpected']:
            raise AssertionError(label + '出现非预期响应')
        return summary

    def scenario(label, concurrency, tasks, expected_conflicts=0):
        start = time.perf_counter()
        with ThreadPoolExecutor(max_workers=concurrency) as executor:
            results = list(executor.map(lambda x: request(*x), tasks))
        return record(label, concurrency, results, time.perf_counter() - start, expected_conflicts)

    hot = scenario('同一商品20名买家竞争', 20, [(i, 'write', 10000) for i in range(20)], 19)
    if hot['successful'] != 1:
        raise AssertionError('热点竞争应只有一笔成功')
    for workers, offset in [(8, 1), (16, 65), (32, 193)]:
        scenario(f'独立商品写入{workers}路', workers, [(i, 'write', 10000 + offset + i) for i in range(workers * 8)])
    for workers, offset in [(8, 500), (16, 600), (32, 800)]:
        scenario(f'读写混合{workers}路', workers, [(i, 'write' if i % 4 == 0 else 'read', 10000 + offset + i) for i in range(workers * 12)])
    scenario('突发96路全读压力', 96, [(i, 'read', 0) for i in range(768)])
    scenario('突发后8路恢复', 8, [(i, 'read', 0) for i in range(64)])
    # 各档次交错顺序，数据集在此阶段保持固定；用三轮时间窗口观察JIT与偶发抖动。
    for repeat, order in enumerate([(8, 32, 16), (16, 8, 32), (32, 16, 8)], 1):
        for workers in order:
            start = time.perf_counter()
            deadline = start + 5
            def worker(index):
                rows = []
                while time.perf_counter() < deadline:
                    rows.append(request(index, 'read', 0))
                return rows
            with ThreadPoolExecutor(max_workers=workers) as executor:
                results = [row for group in executor.map(worker, range(workers)) for row in group]
            record(f'稳定读测量{workers}路·第{repeat}轮', workers, results, time.perf_counter() - start)
    code, result, _ = post(admin, '/operations', {'action': 'check'})
    if code != 200 or not re.search(r'<strong>0</strong>\s*<span>项数据异常', result):
        raise AssertionError('测量后数据一致性检查未通过')
    return {'checks': int(re.search(r'<strong>(\d+)</strong>\s*<span>项检查', result).group(1)),
            'groups': re.findall(r'class="check-group" open><summary><strong>([^<]+)</strong>', result),
            'errors': int(re.search(r'<strong>(\d+)</strong>\s*<span>项数据异常', result).group(1)),
            'warnings': int(re.search(r'<strong>(\d+)</strong>\s*<span>项待维护提示', result).group(1))}


def process_stats(pid):
    command = f"Get-Process -Id {int(pid)} | Select-Object @{{n='cpu_s';e={{$_.CPU}}}},WorkingSet64,PeakWorkingSet64 | ConvertTo-Json -Compress"
    result = subprocess.run(['powershell', '-NoProfile', '-Command', command], capture_output=True, text=True, check=True)
    return json.loads(result.stdout)


if __name__ == '__main__':
    java = shutil.which('java')
    evidence = []
    report = {'environment': {'os': platform.platform(), 'processor': platform.processor(), 'logical_processors': os.cpu_count(),
                             'java': subprocess.run([java, '-version'], capture_output=True, text=True).stderr.strip(),
                             'tomcat': '10.1.61', 'db': 'H2 2.5.252 file', 'min_heap_mib': 128, 'max_heap_mib': 768, 'pool': 12, 'http_threads': 64, 'max_connections': 256,
                             'accept_count': 64, 'listings': 2410, 'test_buyers': 32, 'method': '单机HTTP闭环负载；预热JSP；固定请求量场景后，固定数据集按8/16/32路交错顺序进行三轮5秒稳定读测量；客户端无思考时间'},
              'scenarios': evidence, 'passed': False}
    report['environment']['war_sha256'] = hashlib.sha256((ROOT / 'target/campusloop-web.war').read_bytes()).hexdigest()
    report['environment']['sample_unit'] = '一次用户操作；下单包含POST及重定向后的订单详情GET，读取为HTML GET。吞吐按完成操作计，图片等子资源另计。'
    hardware = ROOT / 'build/capacity-hardware.json'
    if hardware.is_file():
        report['environment']['hardware'] = json.loads(hardware.read_text(encoding='utf-8-sig'))
    try:
        with TemporaryDirectory(prefix='campusloop-capacity-fixture-') as temporary:
            classpath = os.pathsep.join(str(ROOT / part) for part in ['target/test-classes', 'target/classes', '.m2/com/h2database/h2/2.5.252/h2-2.5.252.jar'])
            subprocess.run([java, '-Dfile.encoding=UTF-8', '-cp', classpath, 'campusloop.HttpCapacityFixture', temporary], check=True, creationflags=subprocess.CREATE_NO_WINDOW)
            with server(prepared_data=Path(temporary), threads=64) as environment:
                before = process_stats(environment['pid'])
                wall, cpu = time.perf_counter(), time.process_time()
                report['consistency'] = run(environment, evidence)
                after = process_stats(environment['pid'])
                report['resources'] = {'phase': '包括登录与预热、全部测量及最终检查；JVM启动阶段另计', 'elapsed_s': round(time.perf_counter() - wall, 3),
                                       'server_cpu_s': round(after['cpu_s'] - before['cpu_s'], 3), 'client_cpu_s': round(time.process_time() - cpu, 3),
                                       'server_working_set_bytes': after['WorkingSet64'], 'server_peak_working_set_bytes': after['PeakWorkingSet64']}
                report['passed'] = True
    finally:
        (ROOT / 'build/capacity-measurement.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
