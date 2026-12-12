"""对真实Tomcat进行HTTP检查；使用独立Cookie会话，结果保存在build目录。"""
from html import unescape
from html.parser import HTMLParser
from http.cookiejar import CookieJar
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode, urlparse, parse_qs
from urllib.request import Request, build_opener, ProxyHandler, HTTPCookieProcessor
import json
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BASE = 'http://127.0.0.1:8083'
RESULTS = []


class SelectFields(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.fields, self.current = {}, None
        self.feed(text)

    def handle_starttag(self, tag, attributes):
        attributes = dict(attributes)
        if tag == 'select':
            self.current = attributes.get('name')
            self.fields[self.current] = []
        elif tag == 'option' and self.current:
            self.fields[self.current].append(attributes.get('value'))

    def handle_endtag(self, tag):
        if tag == 'select':
            self.current = None


def client():
    return build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))


def request(opener, path, data=None, accept=None):
    # 这些既有交易用例验证自提路径，显式携带对应业务字段。
    if path == '/orders' and isinstance(data, dict) and data.get('action') == 'create':
        data = {'deliveryMethod': 'PICKUP', **data}
    headers = {'Cache-Control': 'no-cache'}
    if accept:
        headers['Accept'] = accept
    payload = urlencode(data).encode() if data is not None else None
    try:
        with opener.open(Request(BASE + path, payload, headers), timeout=30) as response:
            return response.status, response.read().decode('utf-8'), dict(response.headers)
    except HTTPError as error:
        return error.code, error.read().decode('utf-8'), dict(error.headers)


def check(label, condition):
    RESULTS.append({'check': label, 'passed': bool(condition)})
    if not condition:
        raise AssertionError(label)


def csrf(text):
    return re.search(r'name="csrf" value="([^"]+)"', text).group(1)


def page(opener, path, title, status=200):
    code, text, headers = request(opener, path)
    check(path + ' HTTP状态', code == status)
    check(path + ' UTF-8响应', 'charset=UTF-8' in headers.get('Content-Type', '') or 'charset=utf-8' in headers.get('Content-Type', ''))
    page_title = unescape(re.search(r'<title>(.*?)</title>', text, re.S).group(1))
    check(path + ' 品牌在前的中文标题', page_title.startswith('CampusLoop · ') and title in page_title)
    check(path + ' 公共片段中文', ('校园闲置交易' in text or '工作台' in text or '控制台' in text) and '交易规则与帮助' in text)
    check(path + ' 无典型转码乱码', not any(marker in text for marker in ['é\x97', 'ç½', 'æ\x9c', 'äº¤', 'å\x8f', '\ufffd']))
    return text


def login(opener, username):
    text = request(opener, '/login')[1]
    code, body, _ = request(opener, '/auth', {'csrf': csrf(text), 'action': 'demo', 'username': username, 'returnTo': '/market'})
    check(username + ' 演示登录', code == 200 and '账号菜单' in body)
    return body


def sold_card_checks(buyer, seller):
    for item in [9, 10]:
        code, body, _ = request(buyer, '/favorite', {'csrf': csrf(request(buyer, '/login')[1]), 'id': str(item), 'saved': 'true'}, 'application/json')
        check('收藏保留非在售的公开商品：' + str(item), code == 200 and json.loads(body)['saved'])
    text = request(buyer, '/favorites')[1]
    def card(item):
        match = re.search(r'<article class="product-card(?: [^"]*)?" data-listing-id="' + str(item) + r'">.*?</article>', text, re.S)
        return match.group(0) if match else ''
    sold, reserved, available = card(10), card(9), card(2)
    check('已售收藏使用灰色遮罩并标记已售出', 'class="product-card is-sold"' in sold and 'class="sold-overlay"' in sold and '已售出' in sold)
    check('已售收藏仍可查看详情及取消收藏', '/listing?id=10' in sold and 'aria-label="取消收藏：' in sold and 'disabled' not in sold)
    check('预订收藏保留正确状态且不标为已售出', bool(reserved) and '已被预订' in reserved and 'sold-overlay' not in reserved and 'is-sold' not in reserved)
    check('在售商品保持原有封面', bool(available) and 'sold-overlay' not in available and 'is-sold' not in available)
    mine = request(seller, '/mine?status=SOLD')[1]
    check('我的发布同步显示已售封面遮罩', 'class="manage-photo is-sold"' in mine and 'class="sold-overlay"' in mine)
    check('集市候选仍限定在售商品', 'data-listing-id="10"' not in request(buyer, '/market')[1])
    for item in [9, 10]:
        code, body, _ = request(buyer, '/favorite', {'csrf': csrf(request(buyer, '/login')[1]), 'id': str(item), 'saved': 'false'}, 'application/json')
        check('非在售收藏仍可取消：' + str(item), code == 200 and not json.loads(body)['saved'])


def main():
    anonymous = client()
    check('未登录浏览进入校园账号登录', '欢迎回来，同学' in request(anonymous, '/market')[1])
    guest = client()
    login(guest, 'zhouan')
    market = page(guest, '/market', '闲置集市')
    check('筛选校区选项完整', len(SelectFields(market).fields['campus']) == 3)
    check('首页交易方式文案覆盖自提与快递', '校内自提 · 快递配送' in market and '同校见面，当面确认' not in market)
    check('筛选成色选项完整', len(SelectFields(market).fields['condition']) == 4)
    for path, title in [('/', '闲置集市'), ('/listing?id=1', '微单相机'), ('/login', '校园账号登录'),
                        ('/register', '激活校园账号'), ('/help', '交易规则与帮助'), ('/seller?id=2', '林然的主页')]:
        page(guest, path, title)
    search = page(guest, '/market?' + urlencode({'q': '耳机'}), '闲置集市')
    check('中文搜索正确过滤', '头戴式无线耳机' in search and '微单相机与镜头套装' not in search)
    for word in ['相机', '照相机', '微单照相机']:
        code, camera, _ = request(guest, '/market?' + urlencode({'q': word}))
        products = re.findall(r'<article class="product-card"[^>]*>(.*?)</article>', camera, re.S)
        ids = {int(re.search(r'/listing\?id=(\d+)', product).group(1)) for product in products}
        check(f'首页搜索{word}找到相机且排除无关商品', code == 200 and ids == {1})
        check(f'首页搜索{word}保留原始检索词', f'value="{word}"' in camera)
    code, constrained, _ = request(guest, '/market?' + urlencode({'q': '照相机', 'category': 'books'}))
    check('同义搜索继续遵守分类筛选', code == 200 and '<article class="product-card"' not in constrained)
    injected = page(guest, '/market?' + urlencode({'q': '<script>alert(1)</script>'}), '闲置集市')
    check('搜索内容按普通文本转义', '<script>alert(1)</script>' not in injected and '&lt;script&gt;' in injected)
    page(guest, '/market?budget=0', '这一步需要处理', 400)
    page(guest, '/seller?id=999999', '暂时找不到', 404)
    page(guest, '/match?strategy=UNKNOWN', '这一步需要处理', 400)
    check('缺少CSRF拒绝提交', request(guest, '/auth', {'action': 'demo', 'username': 'suqing'})[0] == 403)
    buyer = client()
    body = login(buyer, 'suqing')
    sold_card_checks(buyer, guest)
    for path, title in [('/favorites', '我的收藏'), ('/mine', '我的发布'), ('/orders', '我的交易'),
                        ('/orders?side=buying', '我的交易'), ('/orders?side=selling', '我的交易'),
                        ('/orders?id=1', 'CL-000001'), ('/orders?id=2', 'CL-000002'),
                        ('/messages', '通知'), ('/publish', '发布闲置'),
                        ('/account', '个人中心'), ('/settings', '资料设置'),
                        ('/mine?status=AVAILABLE', '我的发布'), ('/mine?status=WITHDRAWN', '我的发布'),
                        ('/mine?status=PENDING_REVIEW', '我的发布'), ('/mine?status=SOLD', '我的发布'),
                        ('/orders?status=ongoing', '我的交易'), ('/orders?status=COMPLETED', '我的交易'),
                        ('/messages?kind=trade', '通知'), ('/messages?kind=listing', '通知'),
                        ('/messages?kind=system', '通知'), ('/messages?unread=true', '通知'),
                        ('/market?sort=preferred&budget=300&pickup=' + urlencode({'x': '图书馆南门'})[2:] + '&strategy=BUDGET_FIRST', '闲置集市')]:
        page(buyer, path, title)
    publish = request(buyer, '/publish')[1]
    order_search = request(buyer, '/orders?' + urlencode({'q': '键盘', 'status': 'COMPLETED'}))[1]
    side_links = [parse_qs(urlparse(unescape(link)).query) for link in re.findall(r'href="([^"]+)"', order_search) if urlparse(unescape(link)).path == '/orders' and 'side=' in link]
    check('切换订单视角保留阶段与关键词', len(side_links) >= 3 and all(link.get('q') == ['键盘'] and link.get('status') == ['COMPLETED'] for link in side_links))
    check('发布分类包含全部有效值', SelectFields(publish).fields['category'] == ['', 'digital', 'books', 'life', 'sports', 'other'])
    matching = request(buyer, '/match')[1]
    check('匹配自提地点选项完整', len(SelectFields(matching).fields['pickup']) == 5)
    check('缺省匹配说明当前按成色排序', '当前按成色排序' in matching)
    seller = client(); login(seller, 'linran')
    seller_matches = request(seller, '/match')[1]
    check('匹配排除本人商品并保留他人商品', '微单相机与镜头套装' not in seller_matches and '头戴式无线耳机 · 深灰' in seller_matches)
    page(buyer, '/orders?id=999999', '暂时找不到', 404)
    page(buyer, '/review', '当前操作受限', 403)
    for path in ['/mine?status=invalid', '/mine?page=100001', '/orders?status=invalid', '/messages?kind=invalid']:
        page(buyer, path, '这一步需要处理', 400)
    current = request(buyer, '/market')[1]
    code, response, _ = request(buyer, '/favorite', {'csrf': csrf(current), 'id': '2', 'saved': 'true'}, 'application/json')
    check('收藏接口返回真实状态', code == 200 and json.loads(response)['saved'] is True)
    page(buyer, '/favorites', '我的收藏')
    reviewer = client()
    login(reviewer, 'review')
    page(reviewer, '/review', '商品审核')
    page(reviewer, '/orders?id=1', '当前操作受限', 403)
    status, sprite, _ = request(guest, '/assets/icons/symbols.svg')
    check('本地SVG精灵可冷加载', status == 200)
    tree = ET.fromstring(sprite)
    ids = {symbol.attrib['id'] for symbol in tree}
    used = set(re.findall(r'symbols\.svg(?:\?v=\d+)?#([^"\s]+)', market))
    check('首页引用图标全部存在', used <= ids)
    check('兼容两种原始SVG坐标系', any(symbol.attrib.get('viewBox') == '0 0 24 24' for symbol in tree) and any(symbol.attrib.get('viewBox') == '0 -960 960 960' for symbol in tree))
    check('页面资源全部本地部署', not re.search(r'(?:src|href)=["\']https?://', market))
    from verify_discovery_http import run_checks
    run_checks()
    from verify_interest_http import run_checks as interest_checks
    interest_checks()
    from verify_search_http import run_checks as search_checks
    search_checks()


if __name__ == '__main__':
    try:
        main()
    finally:
        (ROOT / 'build').mkdir(exist_ok=True)
        report = {'passed': sum(result['passed'] for result in RESULTS), 'total': len(RESULTS), 'checks': RESULTS}
        (ROOT / 'build/http-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: report[key] for key in ['passed', 'total']}, ensure_ascii=False))
