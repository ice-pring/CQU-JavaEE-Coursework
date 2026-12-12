"""在隔离真实Tomcat中验收后台导出、下载凭据和当前范围复核。"""
from html import unescape
from pathlib import Path
from urllib.parse import urlencode
import csv
import hashlib
import io
import json
import re
import time
import uuid
import xml.etree.ElementTree as ET
import verify_http as http
from http_test_server import server
from verify_member_http import raw, hidden
from verify_governance_http import post, change

ROOT = Path(__file__).resolve().parents[1]


def create(client, **filters):
    fields = {'action': 'create', 'kind': 'TRADES', 'side': 'all', 'status': 'all',
              'result': 'all', 'q': '', 'requestKey': str(uuid.uuid4()), **filters}
    code, body, _ = post(client, '/exports', fields)
    http.check('导出受理并显示真实任务', code == 200 and 'data-job-id=' in body)
    job = int(re.search(r'data-job-id="(\d+)"', body).group(1))
    return job, fields


def wait(client, job):
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        code, body, _ = http.request(client, f'/exports/status?id={job}')
        if code != 200 or not body.startswith('{'):
            http.check('任务状态JSON可读', False)
        status = json.loads(body)
        if status['terminal']:
            http.check('任务状态JSON可读', True)
            return status
        time.sleep(.15)
    raise AssertionError('导出未在12秒内结束')


def run(environment):
    http.BASE = environment['url']
    buyer, seller, audit, admin, guest = [http.client() for _ in range(5)]
    for client, username in [(buyer, 'suqing'), (seller, 'linran'), (audit, 'admin'), (admin, 'admin')]:
        http.login(client, username)
    for client in [buyer, audit, admin]:
        page = http.page(client, '/exports', '导出任务')
        http.check('导出创建表单与可新建任务数量', '在后台生成' in page and '可新建10份任务' in page)
    page = http.request(buyer, '/exports')[1]
    kinds = http.SelectFields(page).fields['kind']
    http.check('成员只显示交易类型', kinds == ['TRADES'])
    http.check('管理员显示两种真实报表', http.SelectFields(http.request(audit, '/exports')[1]).fields['kind'] == ['TRADES', 'AUDIT'])
    http.check('账号菜单提供导出任务入口', 'href="/exports"' in page)
    http.check('游客引导登录', '欢迎回来' in http.request(guest, '/exports')[1])
    http.check('创建缺少CSRF拒绝', http.request(buyer, '/exports', {'action': 'create'})[0] == 403)
    for path in ['/exports?page=0', '/exports?kind=bogus', '/exports?status=bogus', '/exports?kind=AUDIT&result=bogus', '/exports?id=bad', '/exports/status?id=bad']:
        http.check(path + '无效参数拒绝', http.request(buyer, path)[0] == 400)
    http.check('未知任务返回404', http.request(buyer, '/exports?id=999999')[0] == 404)
    http.check('未知操作返回400', post(buyer, '/exports', {'action': 'bogus'})[0] == 400)
    http.check('成员伪造审计报表请求拒绝', post(buyer, '/exports', {'action': 'create', 'kind': 'AUDIT', 'requestKey': str(uuid.uuid4())})[0] == 403)
    long_query = '<script>test</script>' + '中' * 81
    code, body, _ = post(buyer, '/exports', {'action': 'create', 'kind': 'TRADES', 'requestKey': str(uuid.uuid4()), 'q': long_query})
    http.check('无效表单保留输入且转义', code == 400 and '&lt;script&gt;' in body and '<script>test</script>' not in body)

    job, fields = create(buyer, status='COMPLETED', q='键盘')
    result = wait(buyer, job)
    http.check('后台完成匹配的真实交易记录', result['status'] == 'SUCCEEDED' and result['rows'] == result['total'] == 1)
    detail = http.page(buyer, f'/exports?id={job}', '导出任务')
    http.check('凭据显示范围、角色、快照、策略及SHA256', all(text in detail for text in ['固定读取范围', '本人相关', 'MEMBER', '源数据快照', '创建／发布策略', 'SHA-256', '下载CSV']))
    code, content, headers, _ = raw(buyer, f'/exports/download?id={job}')
    http.check('CSV下载为附件', code == 200 and 'attachment;' in headers.get('Content-Disposition', '') and '.csv' in headers['Content-Disposition'])
    http.check('CSV UTF8 BOM与字节数正确', content.startswith(b'\xef\xbb\xbf') and int(headers['Content-Length']) == len(content))
    http.check('SHA256凭据与实际下载字节一致', headers['X-Report-SHA256'] == hashlib.sha256(content).hexdigest())
    records = list(csv.reader(io.StringIO(content.decode('utf-8-sig'), newline='')))
    http.check('CSV标准解析保留11列表头及筛选结果', len(records) == 2 and len(records[0]) == len(records[1]) == 11 and records[1][0] == 'CL-000002' and '键盘' in records[1][1])
    http.check('CSV使用CRLF', b'\r\n' in content)
    _, replay, _ = post(buyer, '/exports', fields)
    http.check('重复受理返回原任务', f'data-job-id="{job}"' in replay)
    http.check('相同幂等键不同内容返回409', post(buyer, '/exports', {**fields, 'q': '相机'})[0] == 409)
    for suffix in ['', '/status', '/download']:
        http.check('他人不能访问本人导出' + suffix, http.request(seller, f'/exports{suffix}?id={job}')[0] == 404)
    http.check('他人不能取消本人任务', post(seller, '/exports', {'action': 'cancel', 'id': job})[0] == 404)
    http.check('成功结果拒绝迟到的取消', post(buyer, '/exports', {'action': 'cancel', 'id': job})[0] == 409)

    orders = http.request(buyer, '/orders?' + urlencode({'status': 'COMPLETED', 'q': '键盘'}))[1]
    http.check('我的交易导出链接保留个人视角与筛选', '/exports?kind=TRADES&side=personal&status=COMPLETED&q=' in unescape(orders))
    empty, _ = create(buyer, q='肯定不存在的商品')
    http.check('空结果成功生成表头而非失败', wait(buyer, empty)['status'] == 'SUCCEEDED')
    empty_rows = list(csv.reader(io.StringIO(raw(buyer, f'/exports/download?id={empty}')[1].decode('utf-8-sig'))))
    http.check('空导出仅一行表头', len(empty_rows) == 1 and len(empty_rows[0]) == 11)

    broad, _ = create(audit)
    http.check('管理员全范围导出成功', wait(audit, broad)['status'] == 'SUCCEEDED')
    change(admin, [('action', 'role'), ('role', 'ADMIN'), ('label', '管理员'), ('enabled', 'true'), ('grantPermission', 'iam:manage'), ('grantScope', 'ALL'), ('grantReference', ''), ('grantPermission', 'account:manage'), ('grantScope', 'ALL'), ('grantReference', ''), ('grantPermission', 'report:manage'), ('grantScope', 'OWN'), ('grantReference', ''), ('grantPermission', 'report:export'), ('grantScope', 'ALL'), ('grantReference', ''),
                   ('grantPermission', 'order:read'), ('grantScope', 'OWN'), ('grantReference', ''),
                   ('grantPermission', 'audit:read'), ('grantScope', 'OWN'), ('grantReference', ''),
                   ('grantPermission', 'system:read'), ('grantScope', 'ALL'), ('grantReference', '')])
    http.check('范围收缩后旧文件下载立即拒绝', raw(audit, f'/exports/download?id={broad}')[0] == 403)
    scoped = http.request(audit, f'/exports?id={broad}')[1]
    http.check('旧任务元数据仍可看且解释重新导出', '下载CSV' not in scoped and '请重新导出' in scoped)
    current, _ = create(audit)
    result = wait(audit, current)
    http.check('新任务使用收缩后真实范围', result['status'] == 'SUCCEEDED' and result['rows'] == 0)
    audit_job, _ = create(admin, kind='AUDIT', result='SUCCESS', q='report:')
    http.check('审计摘要后台完成', wait(admin, audit_job)['status'] == 'SUCCEEDED')
    audit_bytes = raw(admin, f'/exports/download?id={audit_job}')[1]
    audit_rows = list(csv.reader(io.StringIO(audit_bytes.decode('utf-8-sig'))))
    http.check('审计摘要九列且保留成功筛选', len(audit_rows) > 1 and len(audit_rows[0]) == 9 and all(row[4] == 'SUCCESS' and row[2].startswith('report:') for row in audit_rows[1:]))

    file = next(path for path in (environment['data'] / 'exports').glob('*.csv') if hashlib.sha256(path.read_bytes()).hexdigest() == headers['X-Report-SHA256'])
    changed = bytearray(file.read_bytes()); changed[-3] ^= 1; file.write_bytes(changed)
    http.check('同大小文件篡改在下载时被识别', raw(buyer, f'/exports/download?id={job}')[0] == 409)
    http.check('损坏状态持久化', json.loads(http.request(buyer, f'/exports/status?id={job}')[1])['status'] == 'CORRUPT')
    code, check_page, _ = post(admin, '/operations', {'action': 'check'})
    http.check('导出状态与文件纳入23项检查', code == 200 and '活动任务与容量槽一致' in check_page and '成功导出具有完整凭据' in check_page and '已发布文件存在且大小相符' in check_page)
    icons = ET.fromstring(http.request(guest, '/assets/icons/symbols.svg')[1])
    ids = {symbol.get('id') for symbol in icons}
    used = set(re.findall(r'symbols\.svg#([^"\s]+)', detail))
    http.check('导出页面图标全部本地化且存在', used <= ids and {'description', 'download'} <= ids)
    http.check('导出页面没有外部运行资源', not re.search(r'(?:src|href)=["\']https?://', detail))


if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with server() as environment:
            run(environment)
    finally:
        report = {'passed': sum(row['passed'] for row in http.RESULTS), 'total': len(http.RESULTS), 'isolated': True, 'checks': http.RESULTS}
        (ROOT / 'build/export-http-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: report[key] for key in ['passed', 'total']}, ensure_ascii=False))
