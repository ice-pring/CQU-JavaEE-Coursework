"""真实发布、审核与网页检索，验证本地分词、词典、相关度及显式排序。"""
from pathlib import Path
from urllib.parse import urlencode, urlparse, parse_qs
import json
import re
import verify_http as h
from http_test_server import server
from verify_discovery_http import cards
from verify_gallery_http import upload, png, photos, raw


def run_checks():
    buyer, seller, reviewer = h.client(), h.client(), h.client()
    for client, name in [(buyer, 'suqing'), (seller, 'linran'), (reviewer, 'review')]:
        h.login(client, name)
    for item, expected_count in [(1, 3), (2, 2), (7, 2)]:
        code, detail, _ = h.request(buyer, f'/listing?id={item}')
        gallery = photos(detail)
        h.check(f'演示商品{item}具备配套多图', code == 200 and len(gallery) == expected_count)
        h.check(f'演示商品{item}全部图片可本地读取', all(raw(buyer, path)[0] == 200 for path in gallery))
        h.check(f'商品{item}详情聚焦商品信息', '发布与审核记录' not in detail and 'listing-action-group' in detail
                and 'data-favorite-label' in detail and '聊一聊' in detail)
    owned = h.request(seller, '/listing?id=1')[1]
    h.check('卖家公开详情同样移除发布审核记录', '发布与审核记录' not in owned)
    camera_cards = h.request(buyer, '/market?' + urlencode({'q': '照相机'}))[1]
    h.check('卡片整行展示成色型号与真实痕迹', 'product-attributes' in camera_cards and 'Sony α7 II' in camera_cards
            and '机身底部有轻微使用划痕' in camera_cards and '已说明使用痕迹' not in camera_cards
            and 'class="condition-badge"' not in camera_cards)
    for word, expected in [('单车', {6}), ('BICYCLE', {6}), ('HEADPHONES', {2}),
                           ('头戴式 耳机', {2}), ('耳机 头戴式 无线', {2}), ('ＣＡＭＥＲＡ', {1})]:
        code, body, _ = h.request(buyer, '/market?' + urlencode({'q': word}))
        h.check(f'本地分词与同义词检索 {word}', code == 200 and {item['id'] for item in cards(body)} == expected)
        h.check(f'检索默认选择相关度 {word}', bool(re.search(r'<option value="relevance"\s+selected', body)))
    home = h.request(buyer, '/market')[1]
    h.check('空查询仍默认最新发布', bool(re.search(r'<option value="latest"\s+selected', home)))
    for word in ['耳机 自行车', '𠀀', '%_', "相机' OR '1'='1"]:
        code, body, _ = h.request(buyer, '/market?' + urlencode({'q': word}))
        h.check(f'零结果与字面字符查询 {word}', code == 200 and not cards(body))
    fixture = [
        ('检索回归微单相机', '保存完好，可当面检查。', 500),
        ('闲置检索回归微单相机套装', '保存完好，可当面检查。', 400),
        ('微单相机检索回归', '保存完好，可当面检查。', 300),
        ('检索回归微单摄影套装', '含一台相机，可当面检查。', 200),
        ('检索回归摄影套装', '含微单相机，可当面检查。', 100),
    ]
    expected = []
    for title, description, price in fixture:
        fields = {'title': title, 'category': 'digital', 'campus': '虎溪校区',
                  'pickup': '图书馆南门', 'price': str(price), 'condition': '良好',
                  'description': description, 'defects': '', 'deliveryModes': 'BOTH',
                  'model': 'C7 搜索型号' if not expected else ''}
        code, body, final = upload(seller, '/publish', fields, [png((35, 120, 105))])
        h.check(title + '真实发布进入待审', code == 200 and '待审核' in body)
        item = int(parse_qs(urlparse(final).query)['id'][0])
        pending = h.request(buyer, '/market?' + urlencode({'q': '检索回归微单相机'}))[1]
        h.check(title + '待审阶段对买家不可检索', item not in {row['id'] for row in cards(pending)})
        review = h.request(reviewer, f'/review?id={item}')[1]
        if fields['model']:
            h.check('审核页展示选填型号', fields['model'] in review)
        version = re.search(r'name="version" value="(\d+)"', review).group(1)
        code, _, _ = h.request(reviewer, '/review', {'csrf': h.csrf(review), 'id': item,
                                  'version': version, 'contentVersion': 1,
                                  'decision': 'approve', 'reason': ''})
        h.check(title + '真实审核通过', code == 200)
        expected.append(item)
    query = {'q': '检索回归微单相机'}
    code, body, _ = h.request(buyer, '/market?' + urlencode(query))
    h.check('相关度优先于发布时间和价格', code == 200 and [row['id'] for row in cards(body)] == expected)
    code, body, _ = h.request(buyer, '/market?' + urlencode({'q': 'Ｃ７'}))
    h.check('型号可搜索且统一全半角', code == 200 and [row['id'] for row in cards(body)] == expected[:1])
    for sort, wanted in [('price-low', expected[::-1]), ('price-high', expected), ('latest', expected[::-1])]:
        code, body, _ = h.request(buyer, '/market?' + urlencode({**query, 'sort': sort}))
        h.check('显式排序优先 ' + sort, code == 200 and [row['id'] for row in cards(body)] == wanted)
    for word in ['检索回归 微单 照相机', '照相机 检索回归 微单', '检索回归 微单 CAMERA']:
        code, body, _ = h.request(buyer, '/market?' + urlencode({'q': word}))
        h.check('复合关键词与同义检索 ' + word, code == 200 and {row['id'] for row in cards(body)} == set(expected))
    code, body, _ = h.request(buyer, '/market?' + urlencode({**query, 'budget': 200, 'delivery': 'COURIER'}))
    h.check('相关度继续服从预算与履约筛选', code == 200 and [row['id'] for row in cards(body)] == expected[-2:])


if __name__ == '__main__':
    h.RESULTS.clear()
    try:
        with server() as environment:
            h.BASE = environment['url']
            run_checks()
    finally:
        record = {'passed': sum(row['passed'] for row in h.RESULTS), 'total': len(h.RESULTS),
                  'isolated': True, 'checks': h.RESULTS}
        (Path(__file__).resolve().parents[1] / 'build/search-http-verification.json').write_text(
            json.dumps(record, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: record[key] for key in ['passed', 'total']}))
