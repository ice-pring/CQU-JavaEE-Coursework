"""集市发现回归：真实发布与审核后，检查偏好排序、全局单件随机与弹窗入口。"""
from html import unescape
from pathlib import Path
from urllib.parse import urlencode, urlparse, parse_qs
import json
import re
import verify_http as h
from http_test_server import server
from verify_gallery_http import upload, png


def cards(body):
    result = []
    for article in re.findall(r'<article class="product-card"[^>]*>(.*?)</article>', body, re.S):
        result.append({
            'id': int(re.search(r'/listing\?id=(\d+)', article).group(1)),
            'seller': int(re.search(r'/seller\?id=(\d+)', article).group(1)),
            'html': article,
        })
    return result


def page_links(body):
    pagination = re.search(r'<nav class="pagination"(.*?)</nav>', body, re.S)
    return re.findall(r'href="([^"]+)"', pagination.group(1)) if pagination else []


def run_checks():
    buyer, seller, reviewer = h.client(), h.client(), h.client()
    for client, name in [(buyer, 'suqing'), (seller, 'linran'), (reviewer, 'review')]:
        h.login(client, name)
    expected, own = set(), set()
    delivery_expected = {'PICKUP': set(), 'COURIER': set()}
    # 15件他人商品跨越两页；本人另发2件，验证真实学号身份下的候选集。
    for index in range(17):
        owner = buyer if index < 2 else seller
        fields = {'title': f'发现回归·商品{index:02}', 'category': 'books', 'campus': '虎溪校区',
                  'pickup': '图书馆南门', 'price': str(10 + index), 'condition': '良好',
                  'description': '集市发现功能的隔离验收商品。', 'defects': '',
                  'deliveryModes': ['PICKUP', 'COURIER', 'BOTH'][index % 3]}
        code, body, final = upload(owner, '/publish', fields, [png((60, 120, 90))])
        h.check(f'发现商品{index:02}发布进入审核', code == 200 and '待审核' in body)
        item = int(parse_qs(urlparse(final).query)['id'][0])
        review = h.request(reviewer, f'/review?id={item}')[1]
        version = re.search(r'name="version" value="(\d+)"', review).group(1)
        code, _, _ = h.request(reviewer, '/review', {'csrf': h.csrf(review), 'id': item,
                         'version': version, 'contentVersion': 1, 'decision': 'approve', 'reason': ''})
        h.check(f'发现商品{index:02}审核上架', code == 200)
        (own if index < 2 else expected).add(item)
        if index >= 2:
            for delivery in delivery_expected:
                if fields['deliveryModes'] in [delivery, 'BOTH']:
                    delivery_expected[delivery].add(item)
    prefix = {'q': '发现回归'}
    body = h.request(buyer, '/market?' + urlencode({**prefix, 'sort': 'price-low'}))[1]
    h.check('集市导航合并独立匹配入口', '为你匹配' not in body and '/match' not in body)
    h.check('本人卡片标识与管理入口明确', '我发布的' in body and '管理我的发布：' in body)
    h.check('搜索后保留完整欢迎区与插画', 'hero-compact' not in body and 'class="loop-art"' in body and '好东西，值得再遇见。' in body)
    for sort in ['preferred']:
        params = {**prefix, 'sort': sort}
        body = h.request(buyer, '/market?' + urlencode(params))[1]
        first = cards(body)
        h.check(f'{sort}苏晴首屏排除本人', len(first) == 12 and all(card['seller'] != 1 for card in first))
        links = page_links(body)
        h.check(f'{sort}正确计算两页', len(links) == 2)
        second = cards(h.request(buyer, unescape(links[1]))[1])
        ids = [card['id'] for card in first + second]
        h.check(f'{sort}跨页无重复无遗漏', len(second) == 3 and len(set(ids)) == 15 and set(ids) == expected)
        h.check(f'{sort}仅本人符合时为空', not cards(h.request(buyer, '/market?' + urlencode({'q': '发现回归·商品00', 'sort': sort}))[1]))
        stranger = cards(h.request(seller, '/market?' + urlencode(params))[1])
        h.check(f'{sort}切换林然按新身份排除', len(stranger) == 2 and {card['id'] for card in stranger} == own)
        for delivery in ['PICKUP', 'COURIER']:
            filtered = cards(h.request(buyer, '/market?' + urlencode({**params, 'delivery': delivery}))[1])
            h.check(f'{sort}保留交易方式筛选', {card['id'] for card in filtered} == delivery_expected[delivery])
        random_again = cards(h.request(buyer, '/market?' + urlencode(params))[1])
        h.check(f'{sort}同条件刷新保持分页顺序', [card['id'] for card in first] == [card['id'] for card in random_again])
        category_links = [parse_qs(urlparse(unescape(link)).query) for link in re.findall(r'href="([^"]+)"', body)
                          if urlparse(unescape(link)).path == '/market' and 'category=' in link]
        h.check(f'{sort}切分类保留查询与排序', bool(category_links) and all(link.get('q') == ['发现回归'] and link.get('sort') == [sort] for link in category_links))
    h.check('随机入口独立于列表排序', 'data-random-open' in body and '<option value="random"' not in body and 'data-random-dialog' in body)
    relevant = h.request(buyer, '/market?' + urlencode({'q': '发现回归 商品', 'sort': 'relevance'}))[1]
    relevant_first = cards(relevant)
    relevant_links = page_links(relevant)
    h.check('相关度多词检索正确计算两页', len(relevant_first) == 12 and len(relevant_links) == 2)
    relevant_second = cards(h.request(buyer, unescape(relevant_links[1]))[1])
    relevant_ids = [card['id'] for card in relevant_first + relevant_second]
    h.check('相关度跨页无重复无遗漏且保留本人普通发布', len(relevant_second) == 5 and len(set(relevant_ids)) == 17 and set(relevant_ids) == expected | own)
    h.check('随机弹窗含刷新与详情', 'data-random-refresh' in body and 'data-random-detail' in body and 'aria-labelledby="random-good-title"' in body)
    previous = 0
    for index in range(12):
        code, payload, headers = h.request(buyer, '/random-good?' + urlencode({'previous': previous} if previous else {}), accept='application/json')
        item = json.loads(payload)['item']
        h.check(f'随机{index:02}仅返回一件他人在售商品', code == 200 and isinstance(item, dict) and item['sellerId'] != 1 and item['id'] not in own)
        h.check(f'随机{index:02}刷新避开刚展示商品', item['id'] != previous)
        previous = item['id']
    code, payload, headers = h.request(buyer, '/random-good?' + urlencode({'q': '没有这样的商品', 'category': 'invalid', 'budget': 0, 'campus': 'invalid'}), accept='application/json')
    h.check('随机功能忽略页面筛选条件', code == 200 and json.loads(payload)['item']['sellerId'] != 1)
    h.check('随机响应中文编码及私有缓存', 'application/json' in headers.get('Content-Type', '') and 'UTF-8' in headers.get('Content-Type', '') and headers.get('Cache-Control') == 'no-store')
    h.check('审核账号不能使用学生随机功能', h.request(reviewer, '/random-good')[0] == 403)
    h.check('随机接口要求校园登录', '欢迎回来，同学' in h.request(h.client(), '/random-good')[1])
    for previous in ['0', '-1', 'wrong', '9223372036854775808']:
        h.check(f'随机商品编号边界 {previous}', h.request(buyer, '/random-good?previous=' + previous)[0] == 400)
    h.check('普通价格排序保留本人可管理商品', any(card['seller'] == 1 for card in cards(h.request(buyer, '/market?' + urlencode({**prefix, 'sort': 'price-low'}))[1])))
    legacy = h.request(buyer, '/match?' + urlencode({**prefix, 'strategy': 'BUDGET_FIRST', 'budget': 30}))[1]
    h.check('旧匹配链接迁入集市并保留条件', '偏好排序' in legacy and 'value="30"' in legacy and 'BUDGET_FIRST' in legacy and not any(card['seller'] == 1 for card in cards(legacy)))
    for suffix in ['delivery=BOTH', 'sort=preferred&strategy=UNKNOWN', 'sort=preferred&page=0']:
        h.check(f'无效发现参数受理边界 {suffix}', h.request(buyer, '/market?' + suffix)[0] == 400)
    beyond = h.request(buyer, '/market?' + urlencode({**prefix, 'sort': 'preferred', 'page': 100}))[1]
    h.check('偏好页码超出实际结果时平稳返回空结果', not cards(beyond))


if __name__ == '__main__':
    h.RESULTS.clear()
    try:
        with server() as environment:
            h.BASE = environment['url']
            run_checks()
    finally:
        record = {'passed': sum(item['passed'] for item in h.RESULTS), 'total': len(h.RESULTS), 'checks': h.RESULTS}
        (Path(__file__).resolve().parents[1] / 'build/discovery-http-verification.json').write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: record[key] for key in ['passed', 'total']}))
