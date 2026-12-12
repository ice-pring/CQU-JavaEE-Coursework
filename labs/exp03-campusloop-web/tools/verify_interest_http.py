"""按账号隐藏和恢复：验证CSRF、越权、收藏保留和全局随机候选排除。"""
import json
from pathlib import Path
from urllib.parse import urlencode
import verify_http as h
from http_test_server import server
from verify_discovery_http import cards


def run_checks():
    buyer, other, reviewer = h.client(), h.client(), h.client()
    for client, name in [(buyer, 'suqing'), (other, 'linran'), (reviewer, 'review')]:
        h.login(client, name)

    def change(client, item, action, **extra):
        token = h.csrf(h.request(client, '/login')[1])
        return h.request(client, '/interest', {'csrf': token, 'id': item, 'action': action, **extra}, 'application/json')

    market = h.request(buyer, '/market')[1]
    h.check('每件商品提供三点菜单', market.count('data-product-menu ') == len(cards(market)))
    h.check('菜单包含卖家与不感兴趣选项', 'data-product-seller' in market and 'data-product-hide' in market)
    h.check('个人中心提供恢复入口', '/hidden' in h.request(buyer, '/account')[1])
    h.check('偏好操作拒绝缺失CSRF', h.request(buyer, '/interest', {'id': 2, 'action': 'hide'})[0] == 403)
    h.check('隐藏商品成功并忽略伪造账号', change(buyer, 2, 'hide', userId=2)[0] == 200)
    h.check('重复隐藏保持单条记录', change(buyer, 2, 'hide')[0] == 200 and '1件商品' in h.request(buyer, '/hidden')[1])
    search = '/market?' + urlencode({'q': '头戴式无线耳机'})
    for path in [search, search + '&sort=preferred', '/favorites', '/seller?id=3']:
        h.check(path + '隐藏本人不感兴趣商品', all(card['id'] != 2 for card in cards(h.request(buyer, path)[1])))
    h.check('隐藏不影响其他同学浏览', any(card['id'] == 2 for card in cards(h.request(other, search)[1])))
    h.check('偏好保留商品详情访问能力', h.request(buyer, '/listing?id=2')[0] == 200)
    fresh = h.client(); h.login(fresh, 'suqing')
    h.check('重新登录保留隐藏偏好', all(card['id'] != 2 for card in cards(h.request(fresh, search)[1])))
    h.check('他人恢复无法修改本人的隐藏记录', change(other, 2, 'restore', userId=1)[0] == 200 and '1件商品' in h.request(buyer, '/hidden')[1])
    for index in range(5):
        item = json.loads(h.request(buyer, '/random-good', accept='application/json')[1])['item']
        h.check(f'全局随机排除不感兴趣商品{index}', item['id'] != 2 and item['sellerId'] != 1)
    h.check('恢复显示成功', change(buyer, 2, 'restore')[0] == 200)
    h.check('恢复后集市重新显示商品', any(card['id'] == 2 for card in cards(h.request(buyer, search)[1])))
    h.check('恢复后仍保留收藏关系', any(card['id'] == 2 for card in cards(h.request(buyer, '/favorites')[1])))
    h.check('恢复列表正确显示空结果', '这里还没有商品' in h.request(buyer, '/hidden')[1])
    h.check('本人商品使用发布管理', change(other, 1, 'hide')[0] == 422)
    h.check('未知商品被拒绝', change(buyer, 999999, 'hide')[0] == 404)
    h.check('非法操作被拒绝', change(buyer, 2, 'invalid')[0] == 400)
    h.check('非法商品编号被拒绝', change(buyer, -1, 'hide')[0] == 400)
    h.check('审核账号无法操作学生偏好', change(reviewer, 2, 'hide')[0] == 403)
    h.check('审核账号无法查看学生偏好页', h.request(reviewer, '/hidden')[0] == 403)
    h.check('未登录偏好页进入校园登录', '欢迎回来，同学' in h.request(h.client(), '/hidden')[1])


if __name__ == '__main__':
    h.RESULTS.clear()
    try:
        with server() as environment:
            h.BASE = environment['url']
            run_checks()
    finally:
        result = {'passed': sum(item['passed'] for item in h.RESULTS), 'total': len(h.RESULTS), 'checks': h.RESULTS}
        (Path(__file__).resolve().parents[1] / 'build/interest-http-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: result[key] for key in ['passed', 'total']}))
