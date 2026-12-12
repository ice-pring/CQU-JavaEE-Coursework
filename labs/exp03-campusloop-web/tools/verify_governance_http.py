"""在隔离Tomcat中验证真实会话、动态授权、治理预演及审计的HTTP闭环。"""
from html import unescape
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlparse
import json
import re
import uuid
import verify_http as http
from http_test_server import server
from verify_member_http import raw, hidden, image

ROOT = Path(__file__).resolve().parents[1]


def post(client, path, fields):
    pairs = list(fields.items()) if isinstance(fields, dict) else list(fields)
    # 空工作区的集市没有商品表单；登录页始终提供当前会话的CSRF字段。
    pairs.append(('csrf', http.csrf(http.request(client, '/login')[1])))
    return http.request(client, path, pairs)


def revision(admin):
    return hidden(http.request(admin, '/governance')[1], 'revision')


def preview(admin, fields, expected=200):
    pairs = list(fields.items()) if isinstance(fields, dict) else list(fields)
    pairs.append(('revision', revision(admin)))
    status, body, _ = post(admin, '/governance', pairs)
    http.check('治理预演返回' + str(expected), status == expected)
    if expected != 200:
        return body
    http.check('预演包含真实比较与确认步骤', '完整比较' in body and '确认提交变更' in body)
    return hidden(body, 'token'), body


def commit(admin, token, expected=200):
    status, body, _ = post(admin, '/policy-preview', {'action': 'commit', 'token': token})
    http.check('治理提交返回' + str(expected), status == expected)
    return body


def role(scope='ALL', parent='MEMBER', label='内容审核员'):
    return [('action', 'role'), ('role', 'REVIEWER'), ('label', label), ('enabled', 'true'),
            ('parent', parent), ('grantPermission', 'review:read'), ('grantScope', scope), ('grantReference', ''),
            ('grantPermission', 'review:write'), ('grantScope', scope), ('grantReference', '')]


def change(admin, fields):
    token, _ = preview(admin, fields)
    commit(admin, token)
    return token


def publish(client, title, campus, photo):
    fields = {'title': title, 'category': 'digital', 'campus': campus, 'pickup': '图书馆南门',
              'price': '66.00', 'condition': '良好', 'description': '授权边界验收，按实际校区分别审核。', 'defects': '', 'deliveryModes': 'PICKUP',
              'csrf': http.csrf(http.request(client, '/market')[1])}
    status, data, _, url = raw(client, '/publish', fields, photo)
    http.check(campus + '保存待审商品', status == 200 and '待审核' in data.decode('utf-8'))
    return int(parse_qs(urlparse(url).query)['id'][0]), image(data.decode('utf-8'))


def demo_run(environment):
    http.BASE = environment['url']
    admin, reviewer, buyer, seller, guest = [http.client() for _ in range(5)]
    for client, username in [(admin, 'admin'), (reviewer, 'review'), (buyer, 'suqing'), (seller, 'linran')]:
        http.login(client, username)
    for path, title in [('/admin', '平台管理控制台'), ('/governance', '权限治理'), ('/access', '授权诊断'), ('/audit', '审计记录'), ('/transactions', '交易查阅')]:
        http.page(admin, path, title)
    for path in ['/admin', '/governance', '/audit', '/transactions']:
        http.check('校园准入保护' + path, '欢迎回来' in http.request(guest, path)[1])
        http.check('普通用户管理权限限制' + path, http.request(buyer, path)[0] == 403)
    for path in ['/governance?page=0', '/governance?role=MISSING', '/audit?result=bogus', '/audit?page=0', '/audit?id=999999', '/access?permission=bogus']:
        http.check(path + '输入边界', http.request(admin, path)[0] in (400, 404, 422))
    http.check('治理表单缺CSRF拒绝', http.request(admin, '/governance', {'action': 'snapshot', 'role': 'REVIEWER', 'label': '伪造'})[0] == 403)
    http.check('普通用户伪造治理POST拒绝', post(buyer, '/governance', {'action': 'snapshot', 'role': 'REVIEWER', 'label': '伪造'})[0] == 403)
    photo = (ROOT / 'src/main/webapp/assets/images/keyboard.jpg').read_bytes()
    tiger, tiger_photo = publish(buyer, '虎溪权限验证商品', '虎溪校区', photo)
    sha, sha_photo = publish(buyer, '沙坪坝权限验证商品', '沙坪坝校区', photo)
    http.check('审核员初始全校范围', all(http.request(reviewer, f'/review?id={item}')[0] == 200 for item in [tiger, sha]))
    readonly = http.page(admin, '/transactions?id=1', 'CL-000001')
    http.check('管理员按参与人之外视角查阅', '当前为授权查阅视角' in readonly and 'data-open-dialog="action-dialog"' not in readonly)
    http.check('工作账号禁止代履约', post(admin, '/orders', {'action': 'handover', 'id': 1, 'version': 1, 'requestKey': str(uuid.uuid4())})[0] == 403)
    diagnostic = http.request(admin, '/access')[1]
    http.check('管理员授权诊断为只读', '授权诊断' in diagnostic and 'name="activeRole"' not in diagnostic and 'value="activate"' not in diagnostic)
    http.check('普通用户隐藏权限入口', '我的权限' not in http.request(buyer, '/account')[1] and http.request(buyer, '/access')[0] == 403)
    http.check('审核员隐藏权限入口', http.request(reviewer, '/access')[0] == 403)
    for client in [buyer, reviewer]:
        http.check('普通与审核账号拒绝自行选择角色', post(client, '/access', {'action': 'activate', 'activeRole': 'ADMIN'})[0] == 403)
    http.check('管理员诊断页也停止自行激活', post(admin, '/access', {'action': 'activate'})[0] == 405)
    http.check('当前分配自动提供审核能力', http.request(reviewer, '/review')[0] == 200)
    status, snapshot_page, _ = post(admin, '/governance', {'action': 'snapshot', 'role': 'REVIEWER', 'label': 'HTTP范围调整前'})
    http.check('真实表单保存快照', status == 200 and 'HTTP范围调整前' in snapshot_page)
    snapshot_id = hidden(snapshot_page, 'snapshot')
    baseline = int(revision(admin))
    token, body = preview(admin, role('CAMPUS'))
    http.check('预演列出真实跨校区对象', '沙坪坝权限验证商品' in body and '收回允许项' in body)
    http.check('预演不改变实际策略', int(revision(admin)) == baseline and http.request(reviewer, f'/review?id={sha}')[0] == 200)
    another = http.client(); http.login(another, 'admin')
    http.check('令牌与会话绑定', http.request(another, '/policy-preview?token=' + token)[0] == 409)
    http.check('跨会话提交被拒绝', post(another, '/policy-preview', {'action': 'commit', 'token': token})[0] == 409)
    http.check('预演提交缺CSRF拒绝', http.request(admin, '/policy-preview', {'action': 'commit', 'token': token})[0] == 403)
    commit(admin, token); current = revision(admin)
    http.check('提交只增加一个版本', int(current) == baseline + 1)
    commit(admin, token)
    http.check('重复提交保持版本', revision(admin) == current)
    http.check('已有会话即时受范围约束', http.request(reviewer, f'/review?id={sha}')[0] == 403 and http.request(reviewer, f'/review?id={tiger}')[0] == 200)
    http.check('范围变更同时限制私有照片', raw(reviewer, sha_photo)[0] == 404 and raw(reviewer, tiger_photo)[0] == 200)
    http.check('受限队列总数正确', '3件待审核' in http.request(reviewer, '/review')[1])
    change(admin, {'action': 'restore', 'snapshot': snapshot_id})
    http.check('快照恢复使用相同预演提交链', http.request(reviewer, f'/review?id={sha}')[0] == 200)
    old, _ = preview(admin, role(label='审核员甲')); latest, _ = preview(admin, role(label='审核员乙'))
    commit(admin, latest); commit(admin, old, 409)
    http.check('旧预演拒绝后保留新名称', '审核员乙' in http.request(admin, '/governance')[1])
    preview(admin, [('action', 'membership'), ('user', 5), ('roleCode', 'MEMBER')], 422)
    preview(admin, [('action', 'role'), ('role', 'ADMIN'), ('label', '管理员')], 409)
    preview(admin, role()[:-1], 422)
    change(admin, [('action', 'membership'), ('user', 5)])
    http.check('撤销分配对老会话即时生效', http.request(reviewer, '/review')[0] == 403)
    change(admin, [('action', 'membership'), ('user', 5), ('roleCode', 'REVIEWER'), ('managedCampus', '虎溪校区')])
    http.check('恢复分配后显式激活根恢复生效', http.request(reviewer, '/review')[0] == 200)
    token, body = preview(admin, {'action': 'account', 'user': 2, 'operation': 'freeze', 'reason': 'HTTP冻结验证'})
    http.check('冻结预演保留在售入口', http.request(buyer, '/listing?id=1')[0] == 200)
    commit(admin, token)
    http.check('冻结联动关闭在售入口', http.request(buyer, '/listing?id=1')[0] == 404)
    http.check('冻结保留已有订单', http.request(seller, '/orders?id=1')[0] == 200)
    http.check('冻结提示体现在本人发布', '当前账号暂停新增交易' in http.request(seller, '/mine')[1])
    http.check('审计记录包含拒绝轨迹', 'review:read' in http.request(admin, '/audit?result=DENIED')[1])
    http.check('审计页面隐藏密码散列', 'password_hash' not in http.request(admin, '/audit')[1])


def empty_workspace_run(environment):
    http.BASE = environment['url']
    admin, student = http.client(), http.client()
    password = (environment['data'] / 'initial-accounts.txt').read_text(encoding='utf-8').split('admin : ', 1)[1].strip()
    status, body, _ = post(admin, '/auth', {'action': 'login', 'portal': 'staff', 'username': 'admin', 'password': password})
    http.check('空工作区使用本机初始化管理员', status == 200 and '平台管理控制台' in body)
    http.check('公开激活页解释名单准入', '一次性激活凭据' in http.request(student, '/register')[1])
    http.check('普通访客不能任意注册', post(student, '/auth', {'action': 'register', 'username': '20248888', 'name': '测试同学', 'credential': 'guess', 'password': 'Password1!'})[0] == 422)
    http.check('普通空间关闭演示登录', post(student, '/auth', {'action': 'demo', 'username': 'admin'})[0] == 403)
    status, body, _ = post(admin, '/admin', {'action': 'roster', 'studentNo': '20248888', 'name': '测试同学', 'campus': '沙坪坝校区'})
    credential = unescape(re.search(r'20248888：([^<]+)', body).group(1))
    status, body, _ = post(student, '/auth', {'action': 'register', 'username': '20248888', 'name': '测试同学', 'credential': credential, 'password': 'Password1!'})
    http.check('名单学生在普通空间激活成功', status == 200 and '闲置集市' in body)
    http.check('学生激活保持普通身份', http.request(student, '/admin')[0] == 403)
    http.check('重复激活被拒绝', post(http.client(), '/auth', {'action': 'register', 'username': '20248888', 'name': '重复', 'credential': credential, 'password': 'Password1!'})[0] == 422)


if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with server() as environment:
            demo_run(environment)
        with server(demo=False) as environment:
            empty_workspace_run(environment)
    finally:
        report = {'passed': sum(row['passed'] for row in http.RESULTS), 'total': len(http.RESULTS), 'checks': http.RESULTS}
        (ROOT / 'build').mkdir(exist_ok=True)
        (ROOT / 'build/governance-http-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: report[key] for key in ['passed', 'total']}, ensure_ascii=False))
