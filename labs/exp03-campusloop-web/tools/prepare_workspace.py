"""准备项目固定版本的本地工具与演示资源；资源来源及摘要写入清单。"""
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from urllib.request import Request, urlopen
import hashlib
import json
import re
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'src/main/webapp/assets'
VERSIONS = {'maven': '3.9.16', 'tomcat': '10.1.61'}


def fetch(url, destination):
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        data = destination.read_bytes()
    else:
        request = Request(url, headers={'User-Agent': 'CampusLoop-Coursework/1.0'})
        with urlopen(request, timeout=90) as response:
            data = response.read()
        destination.write_bytes(data)
    return {'path': destination.relative_to(ROOT).as_posix(), 'source': url,
            'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest()}


def prepare_tool(name, version, url):
    archive = ROOT / '.tools/downloads' / (name + '.zip')
    result = fetch(url, archive)
    with urlopen(url + '.sha512', timeout=30) as response:
        checksum = response.read().decode().strip()
    expected = re.search(r'\b[0-9a-fA-F]{128}\b', checksum).group().lower()
    actual = hashlib.sha512(archive.read_bytes()).hexdigest()
    if actual != expected:
        raise ValueError(name + ' SHA-512校验失败')
    directory = ROOT / '.tools' / ('apache-maven-' + version if name == 'maven' else 'apache-tomcat-' + version)
    if not directory.is_dir():
        with zipfile.ZipFile(archive) as bundle:
            bundle.extractall(ROOT / '.tools')
    print(name + ' ' + version + ' 已校验并准备', flush=True)
    return result


def main():
    icons = ('search arrow_back arrow_forward arrow_outward expand_more close add '
             'shopping_bag storefront favorite favorite_border tune place schedule '
             'check check_circle pending local_shipping inventory_2 sell notifications '
             'help_outline logout person open_in_new more_horiz grid_view list '
             'auto_awesome info error_outline chevron_right chevron_left photo_camera '
             'headphones menu_book chair sports_basketball palette laptop task_alt '
             'receipt_long verified shield refresh check_small filter_list delete '
             'north_east location_on forum keyboard_arrow_down lock visibility '
             'recycling account_circle image upload edit bookmark payments history '
             'content_copy radio_button_checked radio_button_unchecked done_all handshake star settings download description '
             'light_mode dark_mode desktop_windows visibility_off keyboard_capslock more_vert').split()
    photo_ids = {
        'camera': '1516035069371-29a1b244cc32',
        'headphones': '1546435770-a3e426bf472b',
        'lamp': '1507473885765-e6ed057f782c',
        'books': '1512820790803-83ca734da794',
        'backpack': '1553062407-98eeb64c6a62',
        'bicycle': '1485965120184-e220f721d03e',
        'keyboard': '1587829741301-dc798b83add3',
        'coffee': '1495474472287-4d71bcdd2085',
        'watch': '1523275335684-37898b6baf30',
    }
    entries, failures = [], []
    with ThreadPoolExecutor(max_workers=8) as pool:
        jobs = {}
        aliases = {'favorite_border': 'favorite', 'place': 'location_on',
                   'help_outline': 'help', 'error_outline': 'error', 'laptop': 'laptop_mac'}
        for icon in icons:
            source_icon = aliases.get(icon, icon)
            url = ('https://raw.githubusercontent.com/google/material-design-icons/master/'
                   f'symbols/web/{source_icon}/materialsymbolsrounded/{source_icon}_24px.svg')
            destination = ASSETS / 'icons' / (icon + '.svg')
            jobs[pool.submit(fetch, url, destination)] = icon
        for name, photo_id in photo_ids.items():
            url = f'https://images.unsplash.com/photo-{photo_id}?auto=format&fit=crop&w=1200&q=88'
            jobs[pool.submit(fetch, url, ASSETS / 'images' / (name + '.jpg'))] = name
        jobs[pool.submit(prepare_tool, 'maven', VERSIONS['maven'],
                        'https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/'
                        f"{VERSIONS['maven']}/apache-maven-{VERSIONS['maven']}-bin.zip")] = 'maven'
        jobs[pool.submit(prepare_tool, 'tomcat', VERSIONS['tomcat'],
                        'https://dlcdn.apache.org/tomcat/tomcat-10/'
                        f"v{VERSIONS['tomcat']}/bin/apache-tomcat-{VERSIONS['tomcat']}.zip")] = 'tomcat'
        jobs[pool.submit(fetch, 'https://raw.githubusercontent.com/google/material-design-icons/master/LICENSE',
                        ROOT / 'licenses/Material-Symbols-Apache-2.0.txt')] = 'icon-license'
        for future in as_completed(jobs):
            try:
                entries.append(future.result())
            except Exception as error:
                failures.append({'name': jobs[future], 'error': str(error)})
                print('失败:', jobs[future], str(error), flush=True)
    manifest = {'versions': VERSIONS, 'assets': sorted(entries, key=lambda x: x['path']),
                'photo_license': 'https://unsplash.com/license', 'failures': failures}
    (ROOT / 'planning/asset-manifest.json').write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'已准备{len(entries)}项，失败{len(failures)}项', flush=True)
    if failures:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
