"""在隔离的真实Tomcat中验证新增工作区、编辑重审、消息、评价及图片快照权限。"""
from html import unescape
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode, parse_qs, urlparse
from urllib.request import Request
import json
import re
import uuid
import verify_http as http
from http_test_server import server

ROOT = Path(__file__).resolve().parents[1]


def raw(client, path, fields=None, file=None):
    headers = {}
    if file is not None:
        boundary = 'CampusLoop' + uuid.uuid4().hex
        chunks = []
        for name, value in (fields or {}).items():
            chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
        chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="photo"; filename="photo.jpg"\r\nContent-Type: image/jpeg\r\n\r\n'.encode() + file + b'\r\n')
        chunks.append(f'--{boundary}--\r\n'.encode())
        data = b''.join(chunks)
        headers['Content-Type'] = 'multipart/form-data; boundary=' + boundary
    else:
        data = urlencode(fields).encode() if fields is not None else None
    try:
        with client.open(Request(http.BASE + path, data, headers), timeout=30) as response:
            return response.status, response.read(), dict(response.headers), response.url
    except HTTPError as error:
        return error.code, error.read(), dict(error.headers), error.url


def hidden(html, name):
    return unescape(re.search(r'name="' + re.escape(name) + r'" value="([^"]*)"', html).group(1))


def image(html):
    return re.search(r'src="(/media/[a-f0-9-]+\.png)"', html).group(1)


def post(client, path, fields, file=None):
    fields = {**({'deliveryModes': 'PICKUP'} if path in ['/publish', '/edit'] else {}), **({'deliveryMethod': 'PICKUP'} if path == '/orders' and fields.get('action') == 'create' else {}), **fields, 'csrf': http.csrf(http.request(client, '/login')[1])}
    status, data, headers, url = raw(client, path, fields, file)
    return status, data.decode('utf-8'), headers, url


def mine_version(client, item):
    body = http.request(client, '/mine')[1]
    return re.search(r'data-withdraw-id="' + str(item) + r'"\s+data-withdraw-version="(\d+)"', body).group(1)


def run(environment):
    http.BASE = environment['url']
    buyer, seller, reviewer, other = http.client(), http.client(), http.client(), http.client()
    http.login(buyer, 'suqing'); http.login(seller, 'linran'); http.login(reviewer, 'review'); http.login(other, 'zhouan')
    for path, title in [('/account', '个人中心'), ('/settings', '资料设置'), ('/mine?status=WITHDRAWN', '我的发布'),
                        ('/messages?kind=trade&unread=true', '通知'), ('/messages?kind=listing', '通知'),
                        ('/messages?kind=system', '通知'), ('/orders?status=ongoing', '我的交易'),
                        ('/orders?side=buying&status=COMPLETED', '我的交易')]:
        http.page(buyer, path, title)
    for path in ['/mine?status=bogus', '/messages?kind=bogus', '/messages?unread=bogus', '/orders?status=bogus', '/mine?page=0', '/settings?page=1']:
        expected = 200 if path == '/settings?page=1' else 400
        http.check(path + ' 参数边界', http.request(buyer, path)[0] == expected)
    photo = (ROOT / 'src/main/webapp/assets/images/keyboard.jpg').read_bytes()
    fields = {'title': 'HTTP验收 · <script>普通文字</script>', 'category': 'digital', 'campus': '虎溪校区', 'pickup': '图书馆南门',
              'price': '45.50', 'condition': '良好', 'description': '完整的商品说明。', 'defects': '', 'draftToken': 'http-draft-receipt'}
    status, body, _, url = post(seller, '/publish', fields, photo)
    item = int(parse_qs(urlparse(url).query)['id'][0])
    old_image = image(body)
    http.check('发布保存真实商品及UTF-8内容', status == 200 and '待审核' in body and '&lt;script&gt;' in body and '<script>普通文字' not in body)
    http.check('发布成功回执定位本人新建草稿', all(value in body for value in ['data-draft-owner="2"', 'data-completed-item="0"', 'data-completed-version="0"', 'data-completed-token="http-draft-receipt"']))
    http.check('草稿回执在结果页只消费一次', 'data-completed-token=""' in http.request(seller, f'/listing?id={item}')[1])
    http.check('待审商品仅持有人可见', http.request(buyer, f'/listing?id={item}')[0] == 404)
    http.check('待审图片对其他学生受控', raw(other, old_image)[0] == 404)
    http.check('待审图片发布者可读', raw(seller, old_image)[0] == 200)
    http.check('待审图片审核者可读', raw(reviewer, old_image)[0] == 200)
    review_page = http.page(reviewer, f'/review?id={item}', '审阅商品信息')
    version = hidden(review_page, 'version')
    http.check('普通用户无法进入审核页', http.request(buyer, f'/review?id={item}')[0] == 403)
    status, body, _, _ = post(reviewer, '/review', {'id': item, 'version': version, 'contentVersion': 1, 'decision': 'reject', 'reason': ''})
    http.check('退回空理由返回422并显示表单', status == 422 and '修改建议' in body and '保存处理结果' in body)
    status, _, _, _ = post(reviewer, '/review', {'id': item, 'version': version, 'contentVersion': 1, 'decision': 'reject', 'reason': '请补充<按键>磨损情况。'})
    http.check('审核退回成功', status == 200)
    mine = http.request(seller, '/mine?status=WITHDRAWN')[1]
    http.check('发布管理展示经过转义的修改建议', '请补充&lt;按键&gt;磨损情况。' in mine and '修改并重新提交' in mine)
    http.check('其他用户不能打开编辑页', http.request(buyer, f'/edit?id={item}')[0] == 404)
    edit = http.page(seller, f'/edit?id={item}', '修改商品')
    edit_version = hidden(edit, 'version')
    http.check('编辑表单保留封面与建议', old_image in edit and '上次修改建议' in edit)
    status, body, _, _ = post(seller, '/edit', {**fields, 'id': item, 'version': edit_version, 'price': '1.001'})
    http.check('编辑失败保留文本且返回422', status == 422 and 'value="1.001"' in body and '完整的商品说明。' in body)
    http.check('失败提交保留草稿且不发送清理回执', 'data-draft-error="true"' in body and 'data-completed-token=""' in body)
    status, body, _, _ = post(seller, '/edit', {**fields, 'id': item, 'version': edit_version, 'defects': '空格键有轻微磨损。'})
    latest_review = http.request(reviewer, f'/review?id={item}')[1]
    http.check('保留原封面也能修改重审', status == 200 and old_image in body and '待审核' in body and '第2版' in latest_review)
    http.check('编辑成功回执定位原商品版本', all(value in body for value in [f'data-completed-item="{item}"', f'data-completed-version="{edit_version}"', 'data-completed-token="http-draft-receipt"']))
    status, _, _, _ = post(reviewer, '/review', {'id': item, 'version': version, 'contentVersion': 1, 'decision': 'approve'})
    http.check('旧审核页返回409', status == 409)
    http.check('旧审核失败后仍未公开', http.request(other, f'/listing?id={item}')[0] == 404)
    latest = http.request(reviewer, f'/review?id={item}')[1]
    status, _, _, _ = post(reviewer, '/review', {'id': item, 'version': hidden(latest, 'version'), 'contentVersion': 2, 'decision': 'approve'})
    http.check('最新版本审核后公开', status == 200 and http.request(other, f'/listing?id={item}')[0] == 200)
    http.check('通过后图片可公开读取', raw(other, old_image)[0] == 200)
    status, body, _, url = post(buyer, '/orders', {'action': 'create', 'listingId': item, 'version': 2, 'requestKey': str(uuid.uuid4())})
    cancelled = int(parse_qs(urlparse(url).query)['id'][0])
    http.check('订单保存新内容价格与原封面', status == 200 and '45.5' in body and old_image in body)
    post(buyer, '/orders', {'action': 'cancel', 'id': cancelled, 'version': 1, 'requestKey': str(uuid.uuid4())})
    post(seller, '/mine', {'action': 'withdraw', 'id': item, 'version': mine_version(seller, item)})
    edit = http.request(seller, f'/edit?id={item}')[1]
    before_files = len(list((environment['data'] / 'uploads').glob('*.png')))
    status, _, _, _ = post(seller, '/edit', {**fields, 'id': item, 'version': 1}, photo)
    http.check('过期编辑上传返回409', status == 409)
    http.check('失败上传清理无引用新文件', len(list((environment['data'] / 'uploads').glob('*.png'))) == before_files)
    status, body, _, _ = post(seller, '/edit', {**fields, 'id': item, 'version': hidden(edit, 'version')}, (ROOT / 'src/main/webapp/assets/images/books.jpg').read_bytes())
    new_image = image(body)
    http.check('编辑可替换封面', status == 200 and new_image != old_image)
    http.check('历史快照图片仍向买家开放', raw(buyer, old_image)[0] == 200)
    http.check('历史快照图片仍向卖家开放', raw(seller, old_image)[0] == 200)
    http.check('历史快照图片对其他学生关闭', raw(other, old_image)[0] == 404)
    http.check('独立审核身份无法读取无关订单快照', raw(reviewer, old_image)[0] == 404)
    latest = http.request(reviewer, f'/review?id={item}')[1]
    post(reviewer, '/review', {'id': item, 'version': hidden(latest, 'version'), 'contentVersion': 3, 'decision': 'approve'})
    _, _, _, url = post(buyer, '/orders', {'action': 'create', 'listingId': item, 'version': 3, 'requestKey': str(uuid.uuid4())})
    order = int(parse_qs(urlparse(url).query)['id'][0])
    http.check('预订商品无法进入编辑页', http.request(seller, f'/edit?id={item}')[0] == 409)
    status, _, _, _ = post(buyer, '/feedback', {'orderId': order, 'rating': 5, 'content': '尚未完成'})
    http.check('未成交评价返回409', status == 409)
    for client, action, version in [(seller, 'accept', 1), (seller, 'handover', 2), (buyer, 'confirm', 3)]:
        status, _, _, _ = post(client, '/orders', {'action': action, 'id': order, 'version': version, 'requestKey': str(uuid.uuid4())})
        http.check(action + ' 履约成功', status == 200)
    status, _, _, _ = post(seller, '/feedback', {'orderId': order, 'rating': 5, 'content': ''})
    http.check('卖家代评返回403', status == 403)
    status, body, _, _ = post(buyer, '/feedback', {'orderId': order, 'rating': 6, 'content': '保留这段输入'})
    http.check('评价错误保留输入及说明', status == 422 and '保留这段输入' in body and '1—5星' in body)
    feedback = {'orderId': order, 'rating': 4, 'content': 'HTTP验收评价：交接顺利。'}
    status, body, _, _ = post(buyer, '/feedback', feedback)
    http.check('成交后可发布评价', status == 200 and feedback['content'] in body)
    status, body, _, _ = post(buyer, '/feedback', feedback)
    http.check('相同评价重试保留唯一记录', status == 200 and body.count('买家已评价') == 1)
    status, body, _, _ = post(buyer, '/feedback', {**feedback, 'rating': 5})
    http.check('不同内容重评返回409并展示原评价', status == 409 and '已经评价过' in body and feedback['content'] in body)
    profile = http.page(other, '/seller?id=2', '林然的主页')
    http.check('卖家口碑来自真实评价', feedback['content'] in profile and '4.0' in profile)
    inbox = http.request(seller, '/messages?kind=trade&unread=true')[1]
    http.check('评价通知进入卖家收件箱', '收到一条成交评价' in inbox)
    message = re.search(r'name="id" value="(\d+)"', inbox).group(1)
    status, _, _, _ = post(buyer, '/messages', {'action': 'read', 'id': message, 'returnTo': '/messages'})
    http.check('伪造他人消息ID返回404', status == 404)
    status, _, _, _ = post(seller, '/messages', {'action': 'read', 'id': message, 'returnTo': '/messages'})
    http.check('本人单条已读成功', status == 200)
    settings = http.request(seller, '/settings')[1]
    values = {'name': '林然', 'campus': '虎溪校区', 'color': 'mint', 'bio': '真实资料测试', 'version': hidden(settings, 'version')}
    status, _, _, _ = post(seller, '/settings', values)
    http.check('资料保存成功', status == 200)
    status, body, _, _ = post(seller, '/settings', {**values, 'bio': '旧页面'})
    http.check('过期资料更新返回409', status == 409 and '另一页面更新' in body)
    http.check('过期资料未覆盖新值', '真实资料测试' in http.request(other, '/seller?id=2')[1])
    # 所有新增页面使用的图标均来自本地精灵，新增表单也进入统一CSRF边界。
    status, sprite, _ = http.request(other, '/assets/icons/symbols.svg')
    http.check('新页面所需本地图标齐全', status == 200 and 'id="star"' in sprite and 'id="settings"' in sprite)
    http.check('资料缺少CSRF返回403', http.request(seller, '/settings', values)[0] == 403)


if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with server() as environment:
            run(environment)
    finally:
        report = {'passed': sum(row['passed'] for row in http.RESULTS), 'total': len(http.RESULTS), 'isolated': True, 'checks': http.RESULTS}
        (ROOT / 'build').mkdir(exist_ok=True)
        (ROOT / 'build/member-http-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: report[key] for key in ['passed', 'total']}, ensure_ascii=False))
