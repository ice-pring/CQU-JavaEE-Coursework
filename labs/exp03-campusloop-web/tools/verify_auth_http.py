"""真实Tomcat验证登录渐进增强、会话轮换与激活重试边界。"""
from pathlib import Path
from urllib.request import HTTPRedirectHandler, HTTPCookieProcessor, ProxyHandler, build_opener, Request
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit, parse_qs
from html.parser import HTMLParser
import hashlib
import json
import verify_http as h
from http_test_server import server

ROOT = Path(__file__).resolve().parents[1]


class AuthPanel(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.panels, self.links, self.inputs, self.scripts = [], [], [], []
        self.feed(text)

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        if 'data-auth-panel' in attrs:
            self.panels.append(attrs)
        if 'data-auth-panel-link' in attrs:
            self.links.append(attrs)
        if tag == 'input':
            self.inputs.append(attrs)
        if tag == 'script':
            self.scripts.append(attrs.get('src', ''))


def check_panel_pages():
    visitor = h.client()
    return_to = '/favorites?category=digital&sort=price'
    csrf = token(visitor)
    for path, portal, action in [('/login', 'student', 'login'), ('/staff-login', 'staff', 'login'),
                                  ('/register', 'student', 'register')]:
        code, text, _ = h.request(visitor, path + '?' + urlencode({'returnTo': return_to}))
        panel = AuthPanel(text)
        h.check('登录区域可独立定位且加载增强脚本：' + path, code == 200 and len(panel.panels) == 1
                and any(urlsplit(src).path.endswith('/assets/auth-panel.js') for src in panel.scripts))
        h.check('身份与激活链接完整保留返回地址：' + path, len(panel.links) >= 2
                and all(parse_qs(urlsplit(link['href']).query).get('returnTo') == [return_to] for link in panel.links)
                and {'/login', '/staff-login'}.issubset({urlsplit(link['href']).path for link in panel.links}))
        values = {item['name']: item.get('value') for item in panel.inputs if item.get('name') in ('portal', 'action', 'returnTo')}
        username = next(item for item in panel.inputs if item.get('id') == 'auth-username')
        h.check('切换后的身份约束与字段对应：' + path, values['portal'] == portal and values['returnTo'] == return_to
                and username.get('inputmode') == ('text' if portal == 'staff' else 'numeric')
                and (username.get('pattern') is None if portal == 'staff' else username.get('pattern') == '[0-9]{8,20}')
                and any(item.get('name') == 'action' and item.get('value') == action for item in panel.inputs))
        h.check('浏览登录入口保持同一会话与CSRF：' + path, h.csrf(text) == csrf)


def token(client):
    return h.csrf(h.request(client, '/login')[1])


def session_id(client):
    jar = next(handler.cookiejar for handler in client.handlers if isinstance(handler, HTTPCookieProcessor))
    return next(cookie.value for cookie in jar if cookie.name == 'JSESSIONID')


def api(client, fields, csrf=None):
    code, text, headers = h.request(client, '/auth', {**fields, 'csrf': token(client) if csrf is None else csrf}, 'application/json')
    h.check('认证响应保持JSON与禁止缓存', headers.get('Content-Type', '').lower().startswith('application/json')
            and headers.get('Cache-Control') == 'no-store')
    return code, json.loads(text)


def run(environment):
    h.BASE = environment['url']
    check_panel_pages()
    student = h.client()
    csrf = token(student)
    before = session_id(student)
    login = {'action': 'login', 'portal': 'student', 'username': '20240001', 'password': 'Demo123!', 'returnTo': '/favorites'}
    code, data = api(student, login, csrf)
    h.check('校园用户成功后返回原页面', code == 200 and data['redirect'] == '/favorites' and '苏晴' in data['message'])
    h.check('登录轮换会话标识', before != session_id(student))
    current = token(student)
    h.check('登录轮换CSRF凭据', csrf != current)
    h.check('异步登录身份实际生效', '苏晴' in h.request(student, '/account')[1])
    code, data = api(student, login, csrf)
    h.check('过期凭据返回可重试的JSON错误', code == 403 and data['csrf'] == current and '凭据' in data['message'])
    h.check('凭据更新后由本人重新提交成功', api(student, login, data['csrf'])[0] == 200)
    code, data = api(h.client(), login, '')
    h.check('空凭据请求被拒绝且返回新凭据', code == 403 and bool(data['csrf']))

    errors = []
    for username, password, portal in [('20240001', 'wrong', 'student'), ('99999999', 'wrong', 'student'),
                                        ('review', 'Demo123!', 'student'), ('20240001', 'Demo123!', 'staff')]:
        client = h.client()
        code, data = api(client, {**login, 'username': username, 'password': password, 'portal': portal})
        errors.append(data['message'])
        h.check('错误凭据或登录入口保持统一错误：' + username + '/' + portal,
                code == 422 and data['field'] == 'password' and password not in json.dumps(data, ensure_ascii=False))
        h.check('失败请求保持游客身份', '欢迎回来，同学' in h.request(client, '/market')[1])
    h.check('账号存在性与身份差异使用统一文案', len(set(errors)) == 1)
    for username, target in [('review', '/review'), ('admin', '/admin')]:
        code, data = api(h.client(), {**login, 'username': username, 'portal': 'staff'})
        h.check('工作账号进入对应首页：' + username, code == 200 and data['redirect'] == target)
    for alias, target in [('suqing', '/market'), ('review', '/review'), ('admin', '/admin')]:
        code, data = api(h.client(), {'action': 'demo', 'username': alias, 'returnTo': '/market'})
        h.check('演示快捷登录共用异步响应：' + alias, code == 200 and data['redirect'] == target)
    for target in ['https://example.invalid/', '//example.invalid/', '/\\example.invalid/', '/market\r\nX-Test: bad', 'relative']:
        code, data = api(h.client(), {**login, 'returnTo': target})
        h.check('非法返回地址回到集市：' + repr(target), code == 200 and data['redirect'] == '/market')
    code, data = api(h.client(), {'action': 'unknown'})
    h.check('未知认证操作返回明确错误', code == 400 and bool(data['message']))

    activation = {'action': 'register', 'username': '20240005', 'credential': 'Campus-20240005',
                  'name': '新同学', 'password': 'a' * 8, 'returnTo': '/mine'}
    for fields, field in [({'username': '123'}, 'username'), ({'credential': 'x' * 81}, 'credential'),
                           ({'name': ''}, 'name'), ({'name': '字' * 21}, 'name'),
                           ({'password': 'a' * 7}, 'password'), ({'password': 'a' * 73}, 'password'),
                           ({'credential': 'wrong'}, 'credential')]:
        code, data = api(h.client(), {**activation, **fields})
        h.check('激活失败定位输入项：' + repr(fields), code == 422 and data['field'] == field)
    activated = h.client()
    code, data = api(activated, activation)
    h.check('8字符密码符合既有策略且激活进入原页面', code == 200 and data['redirect'] == '/mine')
    code, data = api(h.client(), activation)
    h.check('激活完成后重试保持一次性语义', code == 422 and data['field'] == 'credential')
    code, _ = api(h.client(), {**login, 'username': '20240005', 'password': 'a' * 8})
    h.check('结果不确定时可通过学号登录核验激活', code == 200)
    # 原生提交继续走303与JSP，禁用脚本时保留相同的服务端规则。
    native = h.client()
    code, text, _ = h.request(native, '/auth', {**login, 'password': 'wrong', 'csrf': token(native)})
    h.check('原生登录错误保留学号且密码未回填', code == 422 and 'value="20240001"' in text
            and 'value="wrong"' not in text and 'data-auth-feedback' in text)
    h.check('原生错误页保留局部切换入口', len(AuthPanel(text).panels) == 1
            and all(parse_qs(urlsplit(link['href']).query).get('returnTo') == ['/favorites'] for link in AuthPanel(text).links))

    class NoRedirect(HTTPRedirectHandler):
        def redirect_request(self, req, fp, code, msg, headers, newurl):
            return None

    jar = next(handler.cookiejar for handler in native.handlers if isinstance(handler, HTTPCookieProcessor))
    opener = build_opener(ProxyHandler({}), HTTPCookieProcessor(jar), NoRedirect())
    payload = urlencode({**login, 'csrf': token(native)}).encode()
    try:
        opener.open(Request(h.BASE + '/auth', payload), timeout=30)
        raise AssertionError('原生提交应返回303')
    except HTTPError as response:
        h.check('原生成功保持303与原返回地址', response.code == 303 and response.headers['Location'] == '/favorites')


def main():
    h.RESULTS.clear()
    with server() as environment:
        run(environment)
    with server(demo=False) as environment:
        h.BASE = environment['url']
        code, data = api(h.client(), {'action': 'demo', 'username': 'admin'})
        h.check('普通工作区禁止演示登录', code == 403 and '演示' in data['message'])
    result = {'warSha256': hashlib.sha256((ROOT / 'target/campusloop-web.war').read_bytes()).hexdigest(),
              'passed': len(h.RESULTS), 'checks': h.RESULTS}
    (ROOT / 'build/auth-http-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'认证交互HTTP检查通过：{len(h.RESULTS)}项')


if __name__ == '__main__':
    main()
