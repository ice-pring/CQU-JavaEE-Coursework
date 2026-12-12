"""页面回归的隔离入口，复用真实Cookie和表单检查，关闭后保留JSON证据。"""
import json
from pathlib import Path
import verify_http as http
from http_test_server import server

ROOT = Path(__file__).resolve().parents[1]

if __name__ == '__main__':
    http.RESULTS.clear()
    try:
        with server() as environment:
            http.BASE = environment['url']
            http.main()
    finally:
        report = {'passed': sum(r['passed'] for r in http.RESULTS), 'total': len(http.RESULTS), 'isolated': True, 'checks': http.RESULTS}
        (ROOT / 'build/http-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps({key: report[key] for key in ('passed', 'total')}, ensure_ascii=False))
