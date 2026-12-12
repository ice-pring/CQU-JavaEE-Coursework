"""隔离Tomcat验证咨询表单、增量JSON、参与关系、权限变化与历史封面。"""
from concurrent.futures import ThreadPoolExecutor
from html import unescape
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import parse_qs, urlparse, urlencode
import json
import re
import uuid
import verify_http as http
from http_test_server import server
from verify_member_http import post, hidden, mine_version, image, raw
from verify_governance_http import change, post as governance_post

ROOT = Path(__file__).resolve().parents[1]


class CommunicationEntries(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.chat, self.notification, self.badge = None, None, None
        self.feed(text)

    def handle_starttag(self, tag, attributes):
        attributes = dict(attributes)
        if tag == 'a' and 'data-chat-entry' in attributes:
            self.chat = attributes
        elif tag == 'a' and 'data-notification-entry' in attributes:
            self.notification = attributes
        elif tag == 'span' and 'data-chat-badge' in attributes:
            self.badge = attributes


def send(client, fields):
    fields = {**fields, 'csrf': http.csrf(http.request(client, '/login')[1])}
    return http.request(client, '/conversations', fields, 'application/json')


def updates(client, thread=0, after=0, **fields):
    code, body, headers = http.request(client, '/conversations/updates?' + urlencode({'id': thread, 'after': after, **fields}), accept='application/json')
    http.check('增量响应为UTF-8 JSON', code == 200 and 'application/json' in headers.get('Content-Type', ''))
    return json.loads(body)


def run(environment):
    http.BASE = environment['url']
    buyer, seller, other, admin, auditor, reviewer, guest = [http.client() for _ in range(7)]
    for client, account in [(buyer, 'suqing'), (seller, 'linran'), (other, 'zhouan'), (admin, 'admin'), (auditor, 'admin'), (reviewer, 'review')]:
        http.login(client, account)
    entries = CommunicationEntries(http.request(buyer, '/market')[1])
    http.check('左侧消息固定进入私密会话，铃铛固定进入业务通知', entries.chat['href'] == '/conversations' and entries.notification['href'] == '/messages')
    http.check('零未读聊天隐藏导航数字', 'hidden' in entries.badge)
    http.check('工作账号导航保持审核与管理用途', all(CommunicationEntries(http.request(client, route)[1]).chat is None for client, route in [(admin, '/admin'), (reviewer, '/review')]))
    notices = http.request(buyer, '/messages')[1]
    entry = re.search(r'<a[^>]*data-notification-contact[^>]*>(.*?)</a>', notices, re.S).group(1)
    latest = re.search(r'<article class="message-card.*?<h2>(.*?)</h2>', notices, re.S).group(1).strip()
    http.check('通知作为系统会话显示最新一条预览', latest in entry and 'data-notification-pane' in notices)
    http.check('通知和聊天共用侧栏，通知页继续选中消息', CommunicationEntries(notices).chat['aria-current'] == 'page' and 'data-contact-total' in notices)
    http.check('通知内容提供分类筛选与已读操作', '通知类型' in notices and 'data-notification-local' in notices and 'kind=trade' in notices)
    http.check('通知页移除占用空间的宣传标题', '每一次进展，及时知道。' not in notices and 'CAMPUSLOOP / INBOX' not in notices)
    http.check('游客咨询入口引导登录', '欢迎回来' in http.request(guest, '/conversations?listing=1')[1])
    listing = http.request(buyer, '/listing?id=1')[1]
    http.check('商品详情提供咨询入口', '/conversations?listing=1' in listing)
    http.check('本人商品进入管理而非自聊', '/conversations?listing=1' not in http.request(seller, '/listing?id=1')[1])
    draft = http.page(buyer, '/conversations?listing=1', '消息')
    http.check('聊天页移除标题说明区并接入右侧通知切换', '聊清细节，再放心交接。' not in draft and 'data-chat-pane' in draft and 'data-notification-contact' in draft and 'message-center.js' in draft)
    http.check('首条草稿保留商品与对方身份', '林然' in draft and '微单相机与镜头套装' in draft and '发送第一条留言' in draft)
    draft_header = re.search(r'<header class="conversation-peer">(.*?)</header>', draft, re.S).group(1)
    http.check('草稿中的头像和姓名进入对方公开资料', draft_header.count('/seller?id=2') == 2 and '查看林然的个人资料' in draft_header)
    http.check('打开草稿未建立空会话', updates(buyer)['total'] == 0)
    key = str(uuid.uuid4()); special = '私密正文 <script>alert("x")</script>\n中文📦 & \\ 引号"'
    code, text, _ = send(buyer, {'action': 'open', 'source': 'listing', 'sourceId': 1, 'body': special, 'requestKey': key})
    http.check('首条消息原子创建并返回新凭据', code == 200 and 'nextKey' in text)
    receipt = json.loads(text); thread = receipt['thread']
    data = updates(seller, thread)
    http.check('JSON正文逐字符还原', data['messages'][0]['body'] == special and data['unread'] == 1)
    page = http.page(seller, f'/conversations?id={thread}', '消息')
    peer_header = re.search(r'<header class="conversation-peer">(.*?)</header>', page, re.S).group(1)
    http.check('已建立会话的头像按当前参与人指向对方资料', peer_header.count('/seller?id=1') == 2 and '/seller?id=1' in re.search(r'data-contact-row.*?</a>', page, re.S).group(0))
    entries = CommunicationEntries(page)
    http.check('聊天未读时入口分离且导航正确选中', entries.notification['href'] == '/messages' and entries.chat['aria-current'] == 'page' and 'hidden' not in entries.badge)
    http.check('页面将正文作为普通文本', '&lt;script&gt;' in page and '<script>alert' not in page and '中文📦' in page)
    http.check('加载页面保留未读直到已读提交', updates(seller, thread)['unread'] == 1)
    code, replay, _ = send(buyer, {'action': 'open', 'source': 'listing', 'sourceId': 1, 'body': special, 'requestKey': key})
    http.check('同键重复首条复用原消息', code == 200 and json.loads(replay)['sequence'] == 1 and len(updates(seller, thread)['messages']) == 1)
    http.check('同键改变正文返回冲突', send(buyer, {'action': 'open', 'source': 'listing', 'sourceId': 1, 'body': '改变', 'requestKey': key})[0] == 409)
    http.check('已有会话来源直接进入详情', f'data-thread="{thread}"' in http.request(buyer, '/conversations?listing=1')[1])
    for client, label in [(other, '其他买家'), (admin, '管理员'), (auditor, '另一管理员会话')]:
        code, body, _ = http.request(client, f'/conversations?id={thread}')
        http.check(label + '无法读取他人正文', code in (403, 404) and special not in body)
        http.check(label + '无法增量读取他人正文', http.request(client, f'/conversations/updates?id={thread}&after=0')[0] in (403, 404))
        http.check(label + '无法伪造发送参与关系', send(client, {'action': 'send', 'id': thread, 'body': '伪造', 'requestKey': str(uuid.uuid4())})[0] in (403, 404))
    http.check('发送缺少CSRF拒绝', http.request(buyer, '/conversations', {'action': 'send', 'id': thread, 'body': '缺凭据', 'requestKey': str(uuid.uuid4())})[0] == 403)
    for path in ['/conversations?id=0', '/conversations?page=0', '/conversations?unread=bad', '/conversations?view=bad', '/conversations?listing=1&order=1', '/conversations/updates?id=-1', f'/conversations/updates?id={thread}&after=999999', f'/conversations?id={thread}&before=0', '/conversations?q=' + 'x' * 81]:
        http.check(path[:65] + '输入边界', http.request(buyer, path)[0] == 400)
    for body, expected in [(' ', 422), ('x' * 1001, 422), ('一', 200), ('字' * 1000, 200)]:
        http.check('正文长度' + str(len(body)), send(buyer, {'action': 'send', 'id': thread, 'body': body, 'requestKey': str(uuid.uuid4())})[0] == expected)
    before = updates(buyer, thread)['lastSequence']
    seller_key = str(uuid.uuid4())
    sessions = [http.client() for _ in range(4)]
    for client in sessions: http.login(client, 'linran')
    with ThreadPoolExecutor(max_workers=4) as pool:
        results = list(pool.map(lambda client: send(client, {'action': 'send', 'id': thread, 'body': '并发重试同一条', 'requestKey': seller_key}), sessions))
    http.check('并发同键均确认同一序号', all(row[0] == 200 for row in results) and len({json.loads(row[1])['sequence'] for row in results}) == 1)
    http.check('并发重复仅增加一条', updates(buyer, thread)['lastSequence'] == before + 1)
    shown = updates(seller, thread)['lastSequence']
    send(buyer, {'action': 'send', 'id': thread, 'body': '已读请求之前新到达', 'requestKey': str(uuid.uuid4())})
    code, text, _ = send(seller, {'action': 'read', 'id': thread, 'through': shown})
    http.check('已读只推进至客户端展示上界', code == 200 and json.loads(text)['through'] == shown and updates(seller, thread)['unread'] == 1)
    send(seller, {'action': 'read', 'id': thread, 'through': 99999})
    http.check('已读自动限制实际最大序号', updates(seller, thread)['unread'] == 0)
    http.check('聊天读完后隐藏消息导航角标', 'hidden' in CommunicationEntries(http.request(seller, '/conversations')[1]).badge)
    http.check('负数已读上界拒绝', send(seller, {'action': 'read', 'id': thread, 'through': -1})[0] == 400)
    for index in range(35):
        code, _, _ = send(buyer, {'action': 'send', 'id': thread, 'body': f'分页消息{index}', 'requestKey': str(uuid.uuid4())})
        if code != 200: raise AssertionError('分页消息写入失败')
    data = updates(seller, thread)
    http.check('增量批次固定30条并提示后续', len(data['messages']) == 30 and data['more'])
    latest = http.request(seller, f'/conversations?id={thread}')[1]
    positions = [int(value) for value in re.findall(r'data-sequence="(\d+)"', latest)]
    http.check('最新页保留30条且顺序连续', len(positions) == 30 and positions == list(range(positions[0], positions[-1] + 1)))
    older = http.request(seller, f'/conversations?id={thread}&before={positions[0]}')[1]
    http.check('历史页有返回最新入口且无发送框', '正在查看历史记录' in older and '返回最新' in older and 'data-chat-send' not in older)
    http.check('列表模式保持选择为空', 'data-thread="0"' in http.request(seller, '/conversations?view=list')[1])
    http.check('未读筛选按本人会话统计', updates(seller, unread='true')['total'] == 1 and updates(buyer, unread='true')['total'] == 1)
    # 只有咨询引用的旧封面，在换图后仍保留参与人读取权。
    fields = {'title': '咨询封面%_验证', 'category': 'digital', 'campus': '虎溪校区', 'pickup': '图书馆南门', 'price': '66', 'condition': '良好', 'description': '用于验证咨询开始时的上下文。', 'defects': ''}
    code, body, _, location = post(seller, '/publish', fields, (ROOT / 'src/main/webapp/assets/images/keyboard.jpg').read_bytes())
    item = int(parse_qs(urlparse(location).query)['id'][0]); cover = image(body)
    governance_post(reviewer, '/review', {'id': item, 'version': 1, 'contentVersion': 1, 'decision': 'approve'})
    code, text, _ = send(buyer, {'action': 'open', 'source': 'listing', 'sourceId': item, 'body': '请保留当时的商品信息', 'requestKey': str(uuid.uuid4())})
    cover_thread = json.loads(text)['thread']
    post(seller, '/mine', {'action': 'withdraw', 'id': item, 'version': mine_version(seller, item)})
    http.check('下架后已有咨询可以继续', send(buyer, {'action': 'send', 'id': cover_thread, 'body': '继续确认交接', 'requestKey': str(uuid.uuid4())})[0] == 200)
    http.check('下架商品停止新咨询', send(other, {'action': 'open', 'source': 'listing', 'sourceId': item, 'body': '新买家', 'requestKey': str(uuid.uuid4())})[0] == 404)
    edit = http.request(seller, f'/edit?id={item}')[1]
    code, _, _, _ = post(seller, '/edit', {**fields, 'id': item, 'version': hidden(edit, 'version'), 'price': '88'}, (ROOT / 'src/main/webapp/assets/images/books.jpg').read_bytes())
    http.check('换图编辑成功', code == 200)
    http.check('历史咨询封面对参与人可读', raw(buyer, cover)[0] == 200 and raw(seller, cover)[0] == 200)
    http.check('旧封面对游客及非参与人关闭', '欢迎回来，同学'.encode() in raw(guest, cover)[1] and raw(other, cover)[0] == 404 and raw(admin, cover)[0] == 404)
    context = http.request(buyer, f'/conversations?id={cover_thread}')[1]
    http.check('咨询保留原封面价格与版本', cover in context and '¥66' in context and '第1版' in context and '当前商品' not in context)
    http.check('搜索百分号和下划线按字面匹配', updates(buyer, q='%_')['total'] == 1)
    # 同一登录会话自动采用当前角色分配，读取与发送能力分别生效。
    change(admin, [('action', 'role'), ('role', 'CHAT_VIEW'), ('label', '咨询只读'), ('enabled', 'true'), ('grantPermission', 'chat:read'), ('grantScope', 'OWN'), ('grantReference', '')])
    change(admin, [('action', 'membership'), ('user', 1), ('roleCode', 'CHAT_VIEW'), ('managedCampus', '虎溪校区')])
    http.check('新分配在原会话自动生效', http.request(buyer, f'/conversations?id={thread}')[0] == 200)
    http.check('用户自行激活角色的入口已关闭', governance_post(buyer, '/access', {'action': 'activate', 'activeRole': 'CHAT_VIEW'})[0] == 403)
    readonly = http.request(buyer, f'/conversations?id={thread}')[1]
    http.check('只读咨询展示历史与明确提示', '当前角色可查看咨询' in readonly and 'data-chat-send' not in readonly)
    http.check('只读权限拒绝发送', send(buyer, {'action': 'send', 'id': thread, 'body': '越权', 'requestKey': str(uuid.uuid4())})[0] == 403)
    http.check('独立咨询读取权限保留历史封面', raw(buyer, cover)[0] == 200)
    http.check('只读仍能更新已读上界', send(buyer, {'action': 'read', 'id': thread, 'through': 99999})[0] == 200)
    change(admin, [('action', 'role'), ('role', 'CHAT_VIEW'), ('label', '咨询只读'), ('grantPermission', 'chat:read'), ('grantScope', 'OWN'), ('grantReference', '')])
    http.check('停用角色立即关闭正文与旧封面', http.request(buyer, f'/conversations?id={thread}')[0] == 403 and raw(buyer, cover)[0] == 404)
    audit = http.request(admin, '/audit?q=' + urlencode({'q': '私密正文'}).split('=', 1)[1])[1]
    http.check('普通审计没有复制私密正文', special not in audit and '&lt;script&gt;' not in audit)
    code, body, _ = governance_post(admin, '/operations', {'action': 'check'})
    http.check('最终六组23项一致性检查通过', code == 200 and '<strong>23</strong>' in body and '消息序号与已读上界一致' in body and '咨询主体与商品上下文有效' in body)
    http.check('咨询闭环后没有数据异常及待维护项', re.search(r'<strong>0</strong>\s*<span>项数据异常', body) is not None and re.search(r'<strong>0</strong>\s*<span>项待维护提示', body) is not None)


if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with server() as environment: run(environment)
    finally:
        result = {'passed': sum(r['passed'] for r in http.RESULTS), 'total': len(http.RESULTS), 'isolated': True, 'checks': http.RESULTS}
        (ROOT / 'build/conversation-http-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: result[key] for key in ('passed', 'total')}, ensure_ascii=False))
