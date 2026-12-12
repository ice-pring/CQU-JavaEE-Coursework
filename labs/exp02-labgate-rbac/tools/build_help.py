"""开发辅助工具：使用命令行帮助的同一份内容重建离线使用手册。"""
from pathlib import Path
import hashlib,html,re

ROOT=Path(__file__).resolve().parents[1]
source=(ROOT/'resources/help.md').read_text(encoding='utf-8')
parts=re.split(r'^## ([a-z0-9-]+) (.+)\n',source,flags=re.M)
topics=[(parts[i],parts[i+1],parts[i+2].strip()) for i in range(1,len(parts),3)]

def inline(text):
    return re.sub(r'`([^`]+)`',lambda m:'<code>'+m.group(1)+'</code>',html.escape(text))

sections=[]
for ident,title,body in topics:
    paragraphs=[]
    for block in body.split('\n\n'):
        lines=block.splitlines()
        if all(line.startswith('`') and line.endswith('`') for line in lines):
            paragraphs.append('<pre><code>'+html.escape('\n'.join(line[1:-1] for line in lines))+'</code></pre>')
        else:paragraphs.append('<p>'+'<br>'.join(inline(line) for line in lines)+'</p>')
    sections.append('<section id="'+ident+'" data-topic><div class="topic-label">'+ident.upper()+'</div><h2>'+html.escape(title)+'</h2>'+''.join(paragraphs)+'</section>')
navigation=''.join('<a href="#'+ident+'">'+html.escape(title)+'</a>' for ident,title,_ in topics)
digest=hashlib.sha256((ROOT/'resources/help.md').read_bytes()).hexdigest()
page='''<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="help-source-sha256" content="DIGEST"><title>LabGate · 使用指南</title>
<style>
:root{color-scheme:light;--ink:#203743;--teal:#1d7180;--muted:#647985;--line:#d9e4e6}
*{box-sizing:border-box}html{scroll-padding-top:24px}body{margin:0;background:#f4f7f7;color:var(--ink);font-family:Consolas,SimSun,"宋体",monospace;font-size:17px;line-height:1.8}
header{background:#102b36;color:#edf5f6;padding:38px max(30px,calc((100vw - 1160px)/2)) 34px;border-bottom:4px solid #69cbd3}
.brand{font-family:Consolas,monospace;font-size:13px;letter-spacing:.22em;color:#92c9cf}h1{font-size:36px;margin:8px 0 4px;letter-spacing:.1em}header p{margin:0;color:#c7d9dd}
.layout{max-width:1220px;margin:30px auto 60px;padding:0 30px;display:grid;grid-template-columns:235px minmax(0,1fr);gap:28px}
aside{align-self:start;position:sticky;top:24px;padding:20px;background:#fff;border:1px solid var(--line);border-radius:8px}
label{display:block;font-weight:bold;margin-bottom:8px}input{font:inherit;font-size:15px;width:100%;padding:9px 10px;border:1px solid #b7cbd0;border-radius:5px;color:var(--ink);background:#fbfdfd}
input:focus{outline:2px solid #8bcbd3;outline-offset:2px}#count{font-size:13px;color:var(--muted);margin:10px 0 12px}nav a{display:block;color:#355663;text-decoration:none;padding:5px 0;font-size:15px}nav a:hover{color:var(--teal);text-decoration:underline}
main{min-width:0}.intro{padding:17px 23px;background:#e8f2f1;border-left:3px solid #4f9b9e;border-radius:4px;margin-bottom:22px;font-size:16px}
section{background:#fff;border:1px solid var(--line);border-radius:8px;padding:25px 30px;margin:0 0 20px}.topic-label{font-size:11px;letter-spacing:.17em;color:#708c95;font-family:Consolas,monospace}h2{font-size:24px;color:#215969;margin:0 0 16px}p{margin:0 0 16px}p:last-child{margin-bottom:0}
code{font-family:Consolas,SimSun,"宋体",monospace;font-size:.93em;background:#edf3f4;padding:2px 5px;border-radius:3px}pre{background:#142e39;color:#e1f1f3;padding:16px 19px;border-radius:6px;white-space:pre-wrap;overflow-wrap:anywhere;font-size:14px;line-height:1.75}pre code{background:transparent;padding:0;color:inherit}
.empty{padding:24px;border:1px dashed #a6c2c7;background:#fff;color:var(--muted)}[hidden]{display:none!important}footer{text-align:center;color:var(--muted);font-size:13px;padding:0 20px 30px}
@media(max-width:800px){.layout{grid-template-columns:1fr;padding:0 16px;gap:18px;margin-top:20px}aside{position:static}nav{display:none}header{padding:28px 22px}section{padding:22px}h1{font-size:30px}}
@media print{body{background:#fff;color:#000;font-size:11pt}.layout{display:block;padding:0;margin:0}header{background:none;color:#000;padding:0 0 18px;border-bottom:1px solid #777}header p,.brand{color:#444}aside,footer,.intro{display:none}section{border:0;border-radius:0;padding:16px 0;break-inside:auto}h2{break-after:avoid;color:#000;font-size:16pt}pre{background:#eee;color:#000}}
</style></head><body>
<header><div class="brand">LABGATE / HELP</div><h1>使用指南</h1><p>从第一次借用，到看清每一次授权。</p></header>
<div class="layout"><aside><label for="search">查找操作与错误码</label><input id="search" type="search" placeholder="如：核验、OUT_OF_SCOPE" autocomplete="off"><div id="count">全部主题</div><nav aria-label="目录">NAVIGATION</nav></aside>
<main><div class="intro">程序内：输入 <code>h</code> 或 <code>?</code> 打开帮助。支持说明的字段中输入 <code>?</code>，阅读后继续填写原字段。<br>本页可离线使用；中文使用宋体，英文和数字优先使用 Consolas。</div>SECTIONS<div class="empty" id="empty" hidden>没有匹配主题，请换一个关键词。</div></main></div>
<footer>LabGate · 校园实验室权限与借用 · 离线使用指南</footer>
<script>
const input=document.getElementById('search'),sections=[...document.querySelectorAll('[data-topic]')],links=[...document.querySelectorAll('nav a')];
input.addEventListener('input',()=>{const q=input.value.trim().toLowerCase();let found=0;for(const section of sections){const hit=section.textContent.toLowerCase().includes(q);section.hidden=!hit;if(hit)found++;const link=links.find(a=>a.hash==='#'+section.id);if(link)link.hidden=!hit;}document.getElementById('count').textContent=q?'找到 '+found+' 个主题':'全部 '+sections.length+' 个主题';document.getElementById('empty').hidden=found!==0;});
</script></body></html>'''.replace('DIGEST',digest).replace('NAVIGATION',navigation).replace('SECTIONS',''.join(sections))
target=ROOT/'help/使用指南.html'
target.parent.mkdir(parents=True,exist_ok=True)
target.write_text(page,encoding='utf-8')
print(f'Built offline manual: {len(topics)} topics -> {target}')
