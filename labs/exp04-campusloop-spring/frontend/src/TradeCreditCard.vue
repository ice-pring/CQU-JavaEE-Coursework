<script setup>
import Icon from './Icon.vue'

// 买家和卖家分别展示汇总、标签和样本依据，计算口径由服务端维护。
defineProps({ credit: { type: Object, required: true } })
</script>

<template>
  <section class="form-card credit-sheet" aria-labelledby="credit-title">
    <div class="credit-heading">
      <div><h2 id="credit-title">交易信用</h2><p class="subtle">最近 {{ credit.windowDays }} 天的校园交易记录</p></div>
    </div>
    <div class="credit-grid">
      <article v-for="[role, title, icon] in [['seller', '作为卖家', 'storefront'], ['buyer', '作为买家', 'shopping_bag']]"
        :key="role" class="credit-role" :aria-label="title">
        <h3><span class="credit-role-icon"><Icon :name="icon" /></span>{{ title }}</h3>
        <dl class="credit-stats">
          <div><dt>完成交易</dt><dd>{{ credit[role].completed }} <small>笔</small></dd></div>
          <div><dt>收到评分</dt><dd>{{ credit[role].reviews }} <small>条</small></dd></div>
          <div v-if="credit[role].average !== null"><dt>平均评分</dt><dd>{{ credit[role].average }} <small>/ 5</small></dd></div>
        </dl>
        <ul v-if="credit[role].labels.length" class="credit-tags" aria-label="信用标签">
          <li v-for="label in credit[role].labels" :key="label.title">{{ label.title }}</li>
        </ul>
        <p v-else class="credit-empty subtle">信用记录积累中</p>
        <details class="credit-evidence">
          <summary>查看统计依据</summary>
          <ul>
            <li v-for="label in credit[role].labels" :key="label.title">{{ label.title }} · {{ label.basis }}</li>
            <li v-if="role === 'seller' && credit.seller.conditionReports">
              成色反馈相符 {{ credit.seller.conditionMatches }} / {{ credit.seller.conditionReports }} 笔
            </li>
            <li v-if="credit[role].appointments">
              预约前后15分钟内核码 {{ credit[role].punctual }} / {{ credit[role].appointments }} 笔
            </li>
            <li>本人因计划变更取消 {{ credit[role].personalCancellations }} 笔，其余取消 {{ credit[role].otherCancellations }} 笔</li>
          </ul>
        </details>
      </article>
    </div>
    <p class="credit-foot subtle">每项标签至少需有3位不同交易对象参与。预约交接以双方确认的时间与现场核码为准。</p>
  </section>
</template>

<style scoped>
.credit-sheet { margin-block: 18px 24px; }
.credit-heading { margin-bottom: 14px; }
.credit-heading p { margin-top: 3px; }
.credit-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.credit-role { background: var(--wash); border: 1px solid var(--line); border-radius: var(--radius); padding: 16px; }
.credit-role h3 { display: flex; align-items: center; gap: 9px; font-size: 1rem; }
.credit-role-icon {
  display: grid;
  place-items: center;
  inline-size: 32px;
  block-size: 32px;
  color: var(--on-tint);
  background: var(--tint);
  border-radius: min(10px, var(--radius));
}
.credit-stats { display: flex; flex-wrap: wrap; gap: 12px 24px; margin-block: 12px; }
.credit-stats dt { color: var(--muted); font-size: .83rem; }
.credit-stats dd { margin: 1px 0 0; font-size: 1.25rem; font-weight: 700; font-variant-numeric: tabular-nums; }
.credit-stats small { color: var(--muted); font-weight: 400; }
.credit-tags { list-style: none; padding: 0; margin: 0; display: flex; flex-wrap: wrap; gap: 6px; }
.credit-tags li { background: var(--tint); color: var(--on-tint); padding: 3px 8px; border-radius: min(8px, var(--radius)); font-size: .83rem; }
.credit-empty { font-size: .86rem; }
.credit-evidence { margin-top: 10px; color: var(--muted); font-size: .83rem; }
.credit-evidence summary { color: var(--accent); cursor: pointer; }
.credit-evidence ul { margin-block: 5px 0; padding-inline-start: 17px; }
.credit-foot { margin-top: 11px; font-size: .84rem; }
@media (max-width: 680px) { .credit-grid { grid-template-columns: 1fr; } }
</style>
