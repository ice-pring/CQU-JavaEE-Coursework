"""从原始样本生成容量分析，分位数采用排序后ceil(p*n)位置。"""
from pathlib import Path
import hashlib
import json
import math
import statistics

ROOT = Path(__file__).resolve().parents[1]


def percentile(values, fraction):
    ordered = sorted(values)
    return ordered[math.ceil(len(ordered) * fraction) - 1]


def main():
    data = json.loads((ROOT / 'build/capacity-measurement.json').read_text(encoding='utf-8'))
    if not data['passed'] or any(s['unexpected'] for s in data['scenarios']):
        raise ValueError('测量存在未通过的场景')
    env, resources = data['environment'], data['resources']
    war_hash = hashlib.sha256((ROOT / 'target/campusloop-web.war').read_bytes()).hexdigest()
    if env.get('war_sha256') != war_hash:
        raise ValueError('测量对应的WAR与当前构建不同，请先核对版本')
    hardware = env.get('hardware', {})
    cpu = hardware.get('cpu', {}).get('Name', env['processor'])
    memory = hardware.get('memoryBytes', 0) / 1024 ** 3
    total = sum(s['requests'] for s in data['scenarios'])
    consistency = data['consistency']
    lines = ['# 本机容量与并发验证', '',
             f'本轮共记录{total}次用户操作样本，覆盖{len(data["scenarios"])}个场景／轮次。热点竞争按预期受理1笔订单，其余19次返回状态冲突；全部场景的非预期失败为0。负载结束后{len(consistency["groups"])}组{consistency["checks"]}项一致性检查完成，数据异常{consistency["errors"]}项、待维护{consistency["warnings"]}项。', '',
             '## 环境与口径', '',
             f'- {cpu}，{env["logical_processors"]}个逻辑处理器，物理内存约{memory:.1f}GiB。电源方案与电池状态保存在build/capacity-hardware.json。',
             f'- JDK17、Tomcat{env["tomcat"]}、{env["db"]}；JVM初始堆{env["min_heap_mib"]}MiB、最大堆{env["max_heap_mib"]}MiB。',
             f'- HTTP工作线程{env["http_threads"]}，最大连接{env["max_connections"]}，连接积压{env["accept_count"]}；JDBC连接池{env["pool"]}。',
             f'- 初始{env["listings"]}件商品、{env["test_buyers"]}个测量买家；数据文件、端口、容器进程与默认演示空间隔离。',
             '- 服务端和Python负载生成器同机，采用闭环模型；完成一次操作后再发出下一次。先预热JSP，图片等子资源另计。',
             '- 每条样本是一项用户操作。下单包含POST及重定向后的订单详情GET；读取为HTML GET。下表吞吐统一使用“完成操作/秒”。',
             '- 读写混合中25%下单、75%读取。固定量场景之后，数据集保持固定，8／16／32路按交错顺序各做三轮5秒读取窗口，并包含最后在途操作的排空时间。',
             '- p50／p95为原始耗时排序后的ceil(p×n)位置；稳定读表的分位数合并三轮样本计算，吞吐列采用各轮吞吐中位数。', '',
             '## 固定操作量场景', '',
             '| 场景 | 并发 | 操作数 | 完成操作/秒 | p50/ms | p95/ms | 最大/ms | 非预期失败 |',
             '|---|---:|---:|---:|---:|---:|---:|---:|']
    for row in data['scenarios']:
        if row['scenario'].startswith('稳定读测量'):
            continue
        lines.append(f'| {row["scenario"]} | {row["concurrency"]} | {row["requests"]} | {row["requests_per_s"]:.2f} | {row["p50_ms"]:.2f} | {row["p95_ms"]:.2f} | {row["max_ms"]:.2f} | {row["unexpected"]} |')
    lines += ['', '## 三轮固定数据集读取', '',
              '| 并发 | 合并样本数 | 吞吐中位数 | 各轮吞吐范围 | 合并p50/ms | 合并p95/ms |',
              '|---|---:|---:|---:|---:|---:|']
    for workers in (8, 16, 32):
        rows = [s for s in data['scenarios'] if s['scenario'].startswith('稳定读测量') and s['concurrency'] == workers]
        rates = [s['requests_per_s'] for s in rows]
        durations = [sample['ms'] for row in rows for sample in row['samples']]
        lines.append(f'| {workers} | {len(durations)} | {statistics.median(rates):.2f} | {min(rates):.2f}—{max(rates):.2f} | {percentile(durations,.5):.2f} | {percentile(durations,.95):.2f} |')
    lines += ['', '## 资源与解释', '',
              f'计入登录、预热、全部场景和最终检查的观测阶段为{resources["elapsed_s"]:.2f}秒，服务端累计CPU时间{resources["server_cpu_s"]:.2f}秒，客户端累计CPU时间{resources["client_cpu_s"]:.2f}秒。服务端阶段末工作集约{resources["server_working_set_bytes"]/1024**2:.1f}MiB，进程累计峰值约{resources["server_peak_working_set_bytes"]/1024**2:.1f}MiB。进程工作集同时包含Java堆、元空间与本地内存。', '',
              '热点结果验证同一资源的唯一预订；独立商品结果验证不同资源可以并行；混合与稳定读反映本机负载下的完成吞吐和等待；突发后的恢复场景验证服务继续可用。池容量、数据库访问往返、JVM预热、垃圾回收和同机负载生成器都会影响结果。', '',
              '本次样本适用于当前机器、数据规模和运行参数。最终报告按这份实测解释范围与取舍，并保留原始样本。', '',
              '## 快照隔离修正', '',
              '双连接探针先读取表A，另一事务同时更新A与B并提交，再首次读取B。H2普通REPEATABLE_READ实测得到A=1、B=2；SNAPSHOT得到A=1、B=1。计数、关联资料、导出与检查因此统一使用H2 SNAPSHOT。集市页面也将商品、数量和收藏标记合并读取。', '',
              '这与[H2官方隔离说明](https://h2database.com/html/advanced.html#transaction_isolation)一致。确定性交错已加入DatabaseSnapshotTest；原始探针位于build/SnapshotProbe.java及build/snapshot-isolation-probe.log。', '',
              '## 复现', '', '```powershell',
              "& '.\\.tools\\apache-maven-3.9.16\\bin\\mvn.cmd' '-Dmaven.repo.local=.m2' package",
              'python .\\tools\\measure_capacity.py', 'python .\\tools\\summarize_capacity.py', '```', '',
              f'测量WAR SHA-256：`{war_hash}`。完整环境、逐场景样本和资源记录位于build/capacity-measurement.json。', '']
    (ROOT / 'planning/capacity-analysis.md').write_text('\n'.join(lines), encoding='utf-8')
    print(json.dumps({'samples': total, 'unexpected': 0, 'analysis': 'planning/capacity-analysis.md'}, ensure_ascii=False))


if __name__ == '__main__':
    main()
