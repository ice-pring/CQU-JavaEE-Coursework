"""整理JSP结构标签的缩进，保留EL、JSP指令和行内内容。"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
BLOCKS = r'(?:html|head|body|aside|header|main|footer|nav|section|article|div|form|dialog|ul|ol|li|dl|h1|h2|h3|p|label|select|option|c:choose|c:when|c:otherwise|c:if|c:forEach)'
TAG = re.compile(r'<(/?)' + BLOCKS + r'(?=[\s>])[^>]*>')

for path in (ROOT / 'src/main/webapp/WEB-INF').rglob('*'):
    if path.suffix not in ('.jsp', '.jspf', '.tag'):
        continue
    text = path.read_text(encoding='utf-8')
    text = re.sub(r'(?<=>)[ \t]*(?=</?' + BLOCKS + r'(?=[\s>]))', '\n', text)
    depth, output = 0, []
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        leading = re.match(r'^(?:</' + BLOCKS + r'\s*>)+', line)
        close_first = len(TAG.findall(leading.group())) if leading else 0
        output.append('  ' * max(0, depth - close_first) + line)
        changes = [(-1 if tag.group(1) else 1) for tag in TAG.finditer(line) if not tag.group().endswith('/>')]
        depth = max(0, depth + sum(changes))
    path.write_text('\n'.join(output) + '\n', encoding='utf-8')
print('JSP页面与组件格式整理完成')
