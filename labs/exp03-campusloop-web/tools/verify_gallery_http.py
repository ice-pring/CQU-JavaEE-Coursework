"""真实多文件上传、顺序、历史图集权限和失败补偿，使用隔离Tomcat。"""
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import parse_qs, urlparse
from urllib.request import Request
import binascii
import json
import re
import struct
import uuid
import zlib
import verify_http as http
from http_test_server import server
from verify_member_http import hidden, mine_version, post as simple_post
from verify_governance_http import post

ROOT = Path(__file__).resolve().parents[1]
COLORS = [(40 + i * 20, 80 + i * 15, 130 + i * 10) for i in range(6)]


def png(color):
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', binascii.crc32(kind + data) & 0xffffffff)
    raw = b''.join(b'\0' + bytes(color) * 8 for _ in range(8))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 8, 8, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b'')


def upload(client, path, fields, pictures):
    fields = list(fields.items()) if isinstance(fields, dict) else list(fields)
    if path in ['/publish', '/edit'] and not any(k == 'deliveryModes' for k, _ in fields):
        fields.append(('deliveryModes', 'PICKUP'))
    fields.append(('csrf', http.csrf(http.request(client, '/login')[1])))
    boundary = 'Gallery' + uuid.uuid4().hex
    data = []
    for name, value in fields:
        data.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
    for index, image in enumerate(pictures):
        data.append(f'--{boundary}\r\nContent-Disposition: form-data; name="photo"; filename="photo{index}.png"\r\nContent-Type: image/png\r\n\r\n'.encode() + image + b'\r\n')
    data.append(f'--{boundary}--\r\n'.encode())
    request = Request(http.BASE + path, b''.join(data), {'Content-Type': 'multipart/form-data; boundary=' + boundary})
    try:
        with client.open(request, timeout=40) as response:
            return response.status, response.read().decode('utf-8'), response.url
    except HTTPError as error:
        return error.code, error.read().decode('utf-8'), error.url


def photos(body):
    return re.findall(r'data-gallery-index="\d+"[^>]*>\s*<img src="([^"]+)"', body)


def raw(client, path):
    try:
        with client.open(http.BASE + path, timeout=20) as response:
            return response.status, response.read()
    except HTTPError as error:
        return error.code, error.read()


def first_rgb(image):
    compressed = b''; offset = 8
    while offset < len(image):
        size = struct.unpack('>I', image[offset:offset+4])[0]
        kind, data = image[offset+4:offset+8], image[offset+8:offset+8+size]
        if kind == b'IHDR':
            assert data[8] == 8 and data[9] in (2, 6)
        if kind == b'IDAT':
            compressed += data
        offset += size + 12
    # 首行首像素的左侧与上方预测值为0，标准PNG行过滤保留其原始RGB。
    return tuple(zlib.decompress(compressed)[1:4])


def run(environment):
    http.BASE = environment['url']
    seller, buyer, reviewer, other = [http.client() for _ in range(4)]
    for client, account in [(seller, 'linran'), (buyer, 'suqing'), (reviewer, 'review'), (other, 'zhouan')]:
        http.login(client, account)
    fields = {'title': '多角度图集验证', 'category': 'digital', 'campus': '虎溪校区', 'pickup': '图书馆南门', 'price': '66.00',
              'condition': '良好', 'description': '照片与配件对应本次实际内容。', 'defects': '', 'galleryEditor': '1'}
    images = [png(color) for color in COLORS]
    code, body, url = upload(seller, '/publish', fields, images)
    http.check('六文件上传创建待审商品', code == 200 and '待审核' in body)
    item = int(parse_qs(urlparse(url).query)['id'][0]); original = photos(body)
    http.check('详情保留六张图及大图入口', len(original) == 6 and '放大查看商品照片' in body)
    for index, path in enumerate(original):
        status, image = raw(seller, path)
        http.check(f'第{index+1}张顺序与颜色一致', status == 200 and first_rgb(image) == COLORS[index])
        http.check(f'第{index+1}张待审图对其他学生关闭', raw(other, path)[0] == 404)
        http.check(f'第{index+1}张待审图对其他成员关闭', raw(buyer, path)[0] == 404)
    review = http.request(reviewer, f'/review?id={item}')[1]
    http.check('审核页展示全部图集', photos(review) == original)
    post(reviewer, '/review', {'id': item, 'version': hidden(review, 'version'), 'contentVersion': 1, 'decision': 'approve'})
    for path in original:
        http.check('公开图集的每张图片可读取', raw(other, path)[0] == 200)
    code, order_body, _, order_url = simple_post(buyer, '/orders', {'action': 'create', 'listingId': item, 'version': 1, 'requestKey': str(uuid.uuid4())})
    order = int(parse_qs(urlparse(order_url).query)['id'][0])
    http.check('下单保存六张快照', code == 200 and photos(order_body) == original and '下单时的6张照片' in order_body)
    simple_post(buyer, '/orders', {'action': 'cancel', 'id': order, 'version': 1, 'requestKey': str(uuid.uuid4())})
    simple_post(seller, '/mine', {'action': 'withdraw', 'id': item, 'version': mine_version(seller, item)})
    edit = http.request(seller, f'/edit?id={item}')[1]
    http.check('编辑页保留六张原图', edit.count('data-existing-photo=') == 6 and 'multiple' in edit)
    kept = [original[1][1:], original[2][1:]]
    reordered = 'new:1|old:' + kept[0] + '|new:0|old:' + kept[1]
    pairs = list(fields.items()) + [('id', item), ('version', hidden(edit, 'version')), ('keepPhoto', kept[0]), ('keepPhoto', kept[1]), ('photoOrder', reordered)]
    code, body, _ = upload(seller, '/edit', pairs, [png((201, 31, 51)), png((21, 111, 211))])
    current = photos(body)
    http.check('保留追加排序与封面一并提交', code == 200 and len(current) == 4 and current[1] == original[1] and current[3] == original[2])
    http.check('新封面取排序首项', first_rgb(raw(seller, current[0])[1]) == (21, 111, 211))
    http.check('新增照片按指定顺序排列', first_rgb(raw(seller, current[2])[1]) == (201, 31, 51))
    historical = http.request(buyer, f'/orders?id={order}')[1]
    http.check('改图后历史订单仍保留原六张', photos(historical) == original)
    for path in original:
        http.check('历史图向买家保留访问', raw(buyer, path)[0] == 200)
        http.check('历史图向卖家保留访问', raw(seller, path)[0] == 200)
        http.check('历史图对其他学生关闭', raw(other, path)[0] == 404)
    http.check('独立审核员不能读取无关历史图', raw(reviewer, original[0])[0] == 404)
    http.check('审核员能读取当前待审新图', raw(reviewer, current[0])[0] == 200)
    simple_post(seller, '/mine', {'action': 'withdraw', 'id': item, 'version': mine_version(seller, item)})
    edit = http.request(seller, f'/edit?id={item}')[1]
    base = [*fields.items(), ('id', item), ('version', hidden(edit, 'version'))]
    files = lambda: len(list((environment['data'] / 'uploads').glob('*.png')))
    before = files()
    code, _, _ = upload(seller, '/publish', fields, images + [images[0]])
    http.check('第七张在解码前拒绝', code == 422 and files() == before)
    code, body, _ = upload(seller, '/edit', base + [('keepPhoto', 'assets/images/camera.jpg')], [images[0]])
    http.check('伪造引用拒绝且新增文件补偿', code == 422 and files() == before and fields['title'] in body)
    code, _, _ = upload(seller, '/edit', base + [('keepPhoto', current[0][1:]), ('photoOrder', 'new:9')], [images[1]])
    http.check('伪造上传序号拒绝且文件清理', code == 422 and files() == before)
    code, _, _ = upload(seller, '/edit', base, [])
    http.check('空图集拒绝且原封面保留', code == 422 and photos(http.request(seller, f'/listing?id={item}')[1]) == current)
    code, _, _ = upload(seller, '/publish', fields, [images[0], b'not an image'])
    http.check('后续图片损坏时补偿前面的文件', code == 422 and files() == before)
    code, _, _ = upload(buyer, '/edit', base, [images[0]])
    http.check('他人编辑在图像处理前拒绝', code == 404 and files() == before)
    padded = images[0] + bytes(5 * 1024 * 1024 - len(images[0]))
    code, large_body, _ = upload(seller, '/publish', {**fields, 'title': '六张上传大小边界'}, [padded] * 6)
    http.check('六张各5MiB在总请求界限内通过', code == 200 and len(photos(large_body)) == 6)
    count = files()
    code, _, _ = upload(seller, '/publish', fields, [padded + b'x'])
    http.check('单张超5MiB拒绝且无残留', code == 413 and files() == count)
    code, _, _ = upload(seller, '/publish', {**fields, 'padding': 'x' * (2 * 1024 * 1024 + 1)}, [padded] * 6)
    http.check('总请求超32MiB拒绝且无残留', code == 413 and files() == count)


if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with server() as environment:
            run(environment)
    finally:
        result = {'passed': sum(r['passed'] for r in http.RESULTS), 'total': len(http.RESULTS), 'isolated': True, 'checks': http.RESULTS}
        (ROOT / 'build/gallery-http-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: result[key] for key in ('passed', 'total')}, ensure_ascii=False))
