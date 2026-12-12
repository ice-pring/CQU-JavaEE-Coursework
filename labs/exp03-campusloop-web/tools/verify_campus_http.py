"""三身份校园准入与自提/快递完整流程，运行于隔离Tomcat。"""
from pathlib import Path
from html import unescape
from urllib.parse import parse_qs, urlparse, urlencode
import json
import re
import uuid
import verify_http as h
from http_test_server import server
from verify_member_http import hidden, raw
from verify_gallery_http import upload, png, photos

ROOT = Path(__file__).resolve().parents[1]


def post(client, path, fields):
    pairs = list(fields.items()) if isinstance(fields, dict) else list(fields)
    pairs.append(('csrf', h.csrf(h.request(client, '/login')[1])))
    status, body, headers, url = raw(client, path, pairs)
    return status, body.decode('utf-8'), headers, url


def identifier(url):
    return int(parse_qs(urlparse(url).query)['id'][0])


def address(client, detail):
    code, body, _, _ = post(client, '/addresses', {'action': 'save', 'recipient': '测试同学', 'phone': '13812345678',
                                                 'region': '重庆市沙坪坝区', 'detail': detail})
    h.check('地址保存并返回地址簿：' + detail, code == 200 and detail in body)
    return int(re.findall(r'/addresses\?edit=(\d+)', body)[-1])


def run(environment):
    h.BASE = environment['url']
    guest, buyer, seller, reviewer, admin, other = [h.client() for _ in range(6)]
    for path in ['/market', '/listing?id=1', '/seller?id=2', '/match', '/conversations/updates', '/orders',
                 '/media/unknown.png', '/assets/images/keyboard.jpg', '/assets/images%2Fkeyboard.jpg', '/exports/download?id=1']:
        code, body, _, final = raw(guest, path)
        h.check('未登录资源保护：' + path, (code == 200 and '/login' in urlparse(final).path and '欢迎回来，同学'.encode() in body)
                or ('%2F' in path and code == 400))
    for path in ['/login', '/register', '/staff-login', '/help', '/assets/tokens.css', '/assets/brand.svg']:
        h.check('公开入口可用：' + path, raw(guest, path)[0] == 200)
    for client, account in [(buyer, 'suqing'), (seller, 'linran'), (reviewer, 'review'), (admin, 'admin'), (other, 'zhouan')]:
        h.login(client, account)
    for client, route, marker in [(buyer, '/market', '闲置集市'), (reviewer, '/review', '内容审核工作台'), (admin, '/admin', '平台管理控制台')]:
        code, body, _ = h.request(client, route)
        h.check('各身份首页：' + route, code == 200 and marker in body)
        h.check('各身份沿用主题切换：' + route, all(mode in body for mode in ['data-theme-option="light"', 'data-theme-option="dark"', 'data-theme-option="system"']))
    for client in [reviewer, admin]:
        for path in ['/publish', '/mine', '/orders', '/addresses', '/conversations']:
            h.check('工作账号直访交易入口受限：' + path, h.request(client, path)[0] == 403)
        h.check('工作账号伪造下单受限', post(client, '/orders', {'action': 'create', 'listingId': 1, 'version': 1,
                                                         'deliveryMethod': 'PICKUP', 'requestKey': str(uuid.uuid4())})[0] == 403)
    h.check('普通用户访问管理控制台受限', h.request(buyer, '/admin')[0] == 403)
    h.check('审核员访问管理控制台受限', h.request(reviewer, '/admin')[0] == 403)
    h.check('普通用户访问审核队列受限', h.request(buyer, '/review')[0] == 403)
    h.check('管理员交易查阅保持可用', h.request(admin, '/transactions')[0] == 200)
    account = h.request(buyer, '/account')[1]
    h.check('地址管理属于个人中心', '管理地址' in account and 'href="/addresses"' in account)
    h.check('主导航撤下独立地址页', 'href="/addresses"' not in account.split('</aside>', 1)[0])
    h.check('普通菜单撤下权限概念', '我的权限' not in account and 'href="/access"' not in account)
    h.check('地址页保留个人中心层级', '个人中心</a>' in h.request(buyer, '/addresses')[1])
    queue = h.request(reviewer, '/review')[1]
    h.check('演示空间包含三件待审样例', '3件待审核' in queue and all(t in queue for t in ['可调节桌面台灯 · 暖光款','无线头戴耳机 · 附收纳袋','英文读物 · 整组转让']))
    h.check('待审样例覆盖两个校区', '虎溪校区' in queue and '沙坪坝校区' in queue)
    h.check('待审样例对普通浏览隐藏', h.request(buyer, '/listing?id=901')[0] == 404)
    h.check('卖家在本人发布看到待审样例', '可调节桌面台灯 · 暖光款' in h.request(seller, '/mine')[1])

    # 正常登录也核对入口，演示快捷登录与账号口令互相独立。
    wrong = h.client()
    h.check('学号不能从工作入口登录', post(wrong, '/auth', {'action': 'login', 'portal': 'staff', 'username': '20240001', 'password': 'Demo123!'})[0] == 422)
    h.check('工作账号不能从学生入口登录', post(wrong, '/auth', {'action': 'login', 'username': 'review', 'password': 'Demo123!'})[0] == 422)
    for legacy in ['campusreview','audit']:
        h.check('历史快捷身份已关闭：'+legacy,post(h.client(),'/auth',{'action':'demo','username':legacy})[0]==400)
    code, body, _, _ = post(wrong, '/auth', {'action': 'login', 'username': '20240001', 'password': 'Demo123!'})
    h.check('学号口令正常登录', code == 200 and '我的发布' in body)
    activated = h.client()
    h.check('错误激活凭据被拒绝', post(activated, '/auth', {'action': 'register', 'username': '20240005', 'credential': 'wrong', 'name': '新同学', 'password': 'Password1!'})[0] == 422)
    code, body, _, _ = post(activated, '/auth', {'action': 'register', 'username': '20240005', 'credential': 'Campus-20240005', 'name': '新同学', 'password': 'Password1!', 'campus': '虎溪校区', 'role': 'ADMIN'})
    h.check('名单激活忽略伪造校区和身份', code == 200 and h.request(activated, '/admin')[0] == 403)
    publish = h.request(activated, '/publish')[1]
    h.check('发布默认名单校区', re.search(r'<option\s+selected[^>]*>沙坪坝校区', publish) is not None)
    h.check('激活凭据一次性消费', post(h.client(), '/auth', {'action': 'register', 'username': '20240005', 'credential': 'Campus-20240005', 'name': '重复', 'password': 'Password1!'})[0] == 422)
    code, body, _, _ = post(admin, '/admin', {'action': 'roster', 'studentNo': '20245555', 'name': '名单同学', 'campus': '虎溪校区'})
    h.check('管理员录入学生并显示一次性凭据', code == 200 and 'CL-' in body and '20245555' in body)
    h.check('凭据刷新后隐藏', '请保存并单独交付激活凭据' not in h.request(admin, '/admin')[1])
    h.check('重复名单被拒绝', post(admin, '/admin', {'action': 'roster', 'studentNo': '20245555', 'name': '重复', 'campus': '虎溪校区'})[0] == 409)
    h.check('管理员开通专用审核账号', post(admin, '/admin', {'action': 'staff', 'username': 'review_02', 'name': '审核二号', 'kind': 'REVIEWER', 'password': 'Password1!'})[0] == 200)
    staff = h.client()
    code, body, _, final = post(staff, '/auth', {'action': 'login', 'portal': 'staff', 'username': 'review_02', 'password': 'Password1!', 'returnTo': '/market'})
    h.check('新工作账号进入审核首页', code == 200 and urlparse(final).path == '/review' and '内容审核工作台' in body)
    receiver, sender, foreign = address(buyer, '买家原收件地址'), address(seller, '卖家寄件地址'), address(other, '第三人地址')
    h.check('地址归属保护', post(buyer, '/addresses', {'action': 'delete', 'id': foreign, 'version': 1})[0] == 404)
    code, body, _, _ = post(buyer, '/addresses', {'action': 'save', 'recipient': '测试', 'phone': '123', 'region': '重庆市', 'detail': '保持输入'})
    h.check('地址异常保留表单输入', code == 422 and '保持输入' in body and '手机号码' in body)
    fields = {'title': '校园快递完整流程验证', 'category': 'digital', 'campus': '沙坪坝校区', 'pickup': '图书馆南门',
              'price': '88.50', 'condition': '良好', 'description': '验证快递、自提与地址快照。', 'defects': '', 'deliveryModes': 'BOTH'}
    code, body, final = upload(seller, '/publish', fields, [png((44, 130, 100))])
    h.check('商品发布进入审核', code == 200 and '待审核' in body)
    item = identifier(final)
    photo = photos(body)[0]
    h.check('其他学生看不到待审商品', h.request(buyer, f'/listing?id={item}')[0] == 404)
    h.check('其他学生看不到待审图片', raw(buyer, photo)[0] == 404)
    h.check('卖家本人可看待审商品', h.request(seller, f'/listing?id={item}')[0] == 200)
    h.check('卖家主页过滤待审商品', fields['title'] not in h.request(buyer, '/seller?id=2')[1])
    h.check('审核队列跨校区可筛选', fields['title'] in h.request(reviewer, '/review?' + urlencode({'campus': '沙坪坝校区'}))[1]
            and fields['title'] not in h.request(reviewer, '/review?' + urlencode({'campus': '虎溪校区'}))[1])
    review = h.request(reviewer, f'/review?id={item}')[1]
    h.check('退回审核必须写原因', post(reviewer, '/review', {'id': item, 'version': hidden(review, 'version'), 'contentVersion': 1, 'decision': 'reject', 'reason': ''})[0] == 422)
    code, body, _, _ = post(reviewer, '/review', {'id': item, 'version': hidden(review, 'version'), 'contentVersion': 1, 'decision': 'approve', 'reason': ''})
    h.check('通过审核自动上架', code == 200 and h.request(buyer, f'/listing?id={item}')[0] == 200)
    h.check('卖家收到审核结果通知', fields['title'] in h.request(seller, '/messages?type=review')[1])
    detail = h.request(buyer, f'/listing?id={item}')[1]
    h.check('跨校区可看到两种交易方式', 'value="PICKUP"' in detail and 'value="COURIER"' in detail and '沙坪坝校区' in detail)
    key = str(uuid.uuid4())
    draft = {'action': 'create', 'listingId': item, 'version': 1, 'deliveryMethod': 'COURIER', 'addressId': foreign, 'requestKey': key}
    h.check('下单拒绝他人收货地址', post(buyer, '/orders', draft)[0] == 404)
    draft['addressId'] = receiver
    code, body, _, final = post(buyer, '/orders', draft)
    order = identifier(final)
    h.check('快递下单并保存收货信息', code == 200 and '快递配送' in body and '买家原收件地址' in body)
    h.check('下单相同凭据返回原订单', identifier(post(buyer, '/orders', draft)[3]) == order)
    h.check('第三人看不到订单地址', h.request(other, f'/orders?id={order}')[0] == 404)
    h.check('管理员查阅隐藏收寄联系方式', '买家原收件地址' not in h.request(admin, f'/transactions?id={order}')[1])
    h.check('删地址成功', post(buyer, '/addresses', {'action': 'delete', 'id': receiver, 'version': 1})[0] == 200)
    h.check('删除地址后订单原信息保持', '买家原收件地址' in h.request(buyer, f'/orders?id={order}')[1])
    h.check('卖家接单', post(seller, '/orders', {'action': 'accept', 'id': order, 'version': 1, 'requestKey': str(uuid.uuid4())})[0] == 200)
    h.check('缺少物流信息不能发货', post(seller, '/orders', {'action': 'handover', 'id': order, 'version': 2, 'requestKey': str(uuid.uuid4())})[0] == 422)
    shipment = {'action': 'handover', 'id': order, 'version': 2, 'requestKey': str(uuid.uuid4()), 'senderAddressId': foreign, 'carrier': '顺丰速运', 'tracking': 'SF123456789'}
    h.check('发货拒绝他人寄件地址', post(seller, '/orders', shipment)[0] == 404)
    shipment['senderAddressId'] = sender
    code, body, _, _ = post(seller, '/orders', shipment)
    h.check('发货状态与运单同时提交', code == 200 and '等待买家收货' in body and 'SF123456789' in body and '卖家寄件地址' in body)
    h.check('发货凭据可幂等重放', post(seller, '/orders', shipment)[0] == 200)
    post(seller, '/addresses', {'action': 'delete', 'id': sender, 'version': 1})
    h.check('寄件地址删除后快照保持', '卖家寄件地址' in h.request(buyer, f'/orders?id={order}')[1])
    code, body, _, _ = post(buyer, '/orders', {'action': 'confirm', 'id': order, 'version': 3, 'requestKey': str(uuid.uuid4())})
    h.check('快递交易完整完成', code == 200 and '交易已完成' in body)
    # 另一件商品走自提，始终沿用自提地点；混合提交多个方式会被明确拒绝。
    base = {'action': 'create', 'listingId': 1, 'version': 1, 'requestKey': str(uuid.uuid4())}
    h.check('缺少交易方式拒绝', post(buyer, '/orders', base)[0] == 422)
    h.check('多种方式混合提交拒绝', post(buyer, '/orders', list(base.items()) + [('deliveryMethod', 'PICKUP'), ('deliveryMethod', 'COURIER')])[0] == 422)
    base['deliveryMethod'] = 'PICKUP'
    code, body, _, final = post(buyer, '/orders', base)
    pickup = identifier(final)
    h.check('自提无需收货地址', code == 200 and '校内自提' in body and '收货地址' not in body)
    for client, action, version in [(seller, 'accept', 1), (seller, 'handover', 2), (buyer, 'confirm', 3)]:
        code, body, _, _ = post(client, '/orders', {'action': action, 'id': pickup, 'version': version, 'requestKey': str(uuid.uuid4())})
        h.check('自提动作完成：' + action, code == 200)
    h.check('自提交易完整完成', '交易已完成' in body)
    return len(h.RESULTS)


def main():
    h.RESULTS.clear()
    with server() as environment:
        run(environment)
    target = ROOT / 'build/campus-http-verification.json'
    target.write_text(json.dumps({'passed': len(h.RESULTS), 'checks': h.RESULTS}, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'校园准入与履约HTTP检查通过：{len(h.RESULTS)}项')


if __name__ == '__main__':
    main()
