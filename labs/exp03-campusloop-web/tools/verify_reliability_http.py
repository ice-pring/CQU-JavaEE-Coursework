"""真实Tomcat验收超时回收、运行权限、投影重放和持久化检查结果。"""
from html import unescape
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import os
import re
import shutil
import subprocess
import time
import verify_http as http
from http_test_server import server

ROOT = Path(__file__).resolve().parents[1]


def post(client, path, fields):
    return http.request(client, path, {**fields, 'csrf': http.csrf(http.request(client, '/login')[1])})


def run(environment):
    http.BASE = environment['url']
    order = json.loads((environment['data'] / 'http-fixture.json').read_text(encoding='utf-8'))['order']
    admin, auditor, buyer, seller, guest = [http.client() for _ in range(5)]
    for client, name in [(admin, 'admin'), (auditor, 'review'), (buyer, 'suqing'), (seller, 'linran')]:
        http.login(client, name)
    end = time.monotonic() + 10
    while time.monotonic() < end:
        code, body, _ = http.request(buyer, f'/orders?id={order}')
        if '超时未接单，交易已关闭' in body:
            break
        time.sleep(0.2)
    http.check('后台维护器实际关闭预先到期的订单', code == 200 and '超时未接单，交易已关闭' in body)
    http.check('超时关闭时间线明确显示系统身份', '系统维护' in body and '接单超时，订单关闭' in body)
    http.check('超时关闭保留原快照并移除履约按钮', '微单相机与镜头套装' in body and 'data-open-dialog="action-dialog"' not in body)
    http.check('到期回收后商品重新公开', http.request(buyer, '/listing?id=1')[0] == 200)
    http.page(buyer, '/orders?status=EXPIRED', '我的交易')
    http.check('超时终态出现在专门筛选中', f'CL-{order:06d}' in http.request(buyer, '/orders?status=EXPIRED')[1])
    http.check('超时终态退出进行中列表', f'CL-{order:06d}' not in http.request(buyer, '/orders?status=ongoing')[1])
    expired_forgery = post(seller, '/orders', {'action': 'accept', 'id': order, 'version': 1, 'requestKey': 'expired-order-forged-key-0001'})
    http.check('伪造超时后接单返回409', expired_forgery[0] == 409)

    page = http.page(admin, '/operations', '运行中心')
    http.check('运行中心展示真实维护器和积压', '维护器运行中' in page and '等待重试' in page and '数据库返回状态23513' in page)
    http.check('运行中心具备维护与重放入口', '执行一次维护' in page and '重放通知事件' in page)
    audit_status, audit_view, _ = http.request(auditor, '/operations?state=retry')
    http.check('审核员的内容职责与运行管理分离', audit_status == 403 and '执行一次维护' not in audit_view and '重放通知事件' not in audit_view)
    http.check('普通成员无法查看运行中心', http.request(buyer, '/operations')[0] == 403)
    http.check('游客访问运行中心引导登录', '欢迎回来' in http.request(guest, '/operations')[1])
    for path, expected in [('/operations?state=bogus', 400), ('/operations?page=0', 400),
                           ('/operations?run=invalid', 400), ('/operations?run=999999', 404)]:
        http.check(path + '参数边界', http.request(admin, path)[0] == expected)
    http.check('运行维护缺少CSRF拒绝', http.request(admin, '/operations', {'action': 'maintain'})[0] == 403)
    http.check('只读身份伪造维护POST拒绝', post(auditor, '/operations', {'action': 'maintain'})[0] == 403)

    status, retry_page, _ = http.request(admin, '/operations?state=retry')
    event = re.search(r'name="event" value="(\d+)"', retry_page).group(1)
    http.check('只读身份伪造重放POST拒绝', post(auditor, '/operations', {'action': 'replay', 'event': event})[0] == 403)
    http.check('未知通知事件返回404', post(admin, '/operations', {'action': 'replay', 'event': 999999})[0] == 404)
    code, body, _ = post(admin, '/operations', {'action': 'replay', 'event': event})
    http.check('管理员真实重放恢复送达', code == 200 and '通知事件已重放' in body)
    http.check('成功恢复后重试筛选为空', '当前筛选下暂无通知事件' in http.request(admin, '/operations?state=retry')[1])
    messages = http.request(seller, '/messages')[1]
    http.check('原始通知补入实际收件箱', messages.count('有同学想接过你的闲置') == 1)
    post(seller, '/messages', {'action': 'all', 'returnTo': '/messages'})
    post(admin, '/operations', {'action': 'replay', 'event': event})
    messages = http.request(seller, '/messages')[1]
    http.check('二次重放保持收件记录唯一', messages.count('有同学想接过你的闲置') == 1)
    http.check('二次重放保留已读状态', '未读消息已经看完了' in http.request(seller, '/messages?unread=true')[1])

    code, body, _ = post(admin, '/operations', {'action': 'check'})
    http.check('运行查看权限可执行并保存只读检查', code == 200 and '一致性检查已完成' in body)
    http.check('同一检查显示23项规则及六个组合分组', re.search(r'<strong>23</strong>\s*<span>项检查', body) is not None and all(label in body for label in ['交易资源', '内容与账号', '事件与维护', '导出任务与文件', '商品咨询', '校园与履约']))
    http.check('恢复后检查没有数据异常', re.search(r'<strong>0</strong>\s*<span>项数据异常', body) is not None)
    run_id = re.search(r'<option value="(\d+)" selected>', body).group(1)
    http.check('已保存检查可单独回看', http.request(admin, '/operations?run=' + run_id)[0] == 200)
    http.check('普通用户伪造检查POST拒绝', post(buyer, '/operations', {'action': 'check'})[0] == 403)
    http.check('未知运行操作返回400', post(admin, '/operations', {'action': 'unknown'})[0] == 400)
    http.check('管理员手动维护受理成功', post(admin, '/operations', {'action': 'maintain'})[0] == 200)
    audit = http.request(admin, '/audit')[1]
    http.check('运行检查、维护与重放留下审计', all(code in audit for code in ['system:check', 'system:maintain', 'notification:replay']))
    http.check('系统超时审计使用明确系统身份', '系统维护' in http.request(admin, '/audit?q=order%3Aexpire')[1])
    http.check('运行页面静态资源全部来自本地', not re.search(r'(?:src|href)=["\']https?://', page))


if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with TemporaryDirectory(prefix='campusloop-reliability-fixture-') as temporary:
            java = shutil.which('java')
            classpath = os.pathsep.join(str(ROOT / part) for part in ['target/test-classes', 'target/classes', '.m2/com/h2database/h2/2.5.252/h2-2.5.252.jar'])
            subprocess.run([java, '-Dfile.encoding=UTF-8', '-cp', classpath, 'campusloop.HttpReliabilityFixture', temporary], check=True,
                           creationflags=subprocess.CREATE_NO_WINDOW if hasattr(subprocess, 'CREATE_NO_WINDOW') else 0)
            with server(prepared_data=Path(temporary)) as environment:
                run(environment)
    finally:
        report = {'passed': sum(row['passed'] for row in http.RESULTS), 'total': len(http.RESULTS), 'isolated': True, 'checks': http.RESULTS}
        (ROOT / 'build').mkdir(exist_ok=True)
        (ROOT / 'build/reliability-http-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: report[key] for key in ['passed', 'total']}, ensure_ascii=False))
