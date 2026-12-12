<script setup>
import Icon from './Icon.vue'
import { session } from './api.js'

const topics = [
  ['search', '浏览与发布', [
    ['怎样找到想要的商品？', '顶栏可按商品名、型号和常见同义词搜索。集市可按校区、预算、成色、交易方式筛选，并按时间、价格或偏好排序。'],
    ['偏好匹配分怎么算？', '预算节余、商品成色和自提地点是三个分项。预算和地点未填写时不参与计分，剩余权重重新归一化。展开卡片即可查看各项贡献。偏好排序排除本人商品。'],
    ['怎样管理发布和退回意见？', '在「我的发布」按状态查看商品及处理记录。在售或待审核商品可撤回，已下架商品可修改后重新提交，也可删除。已有订单和咨询保留历史快照。'],
    ['草稿和商品照片怎样保存？', '文字草稿按账号和商品保存在当前浏览器。支持 1–6 张 JPEG 或 PNG，第一张为封面。恢复草稿时新图需要重选，修改商品时可保留现有照片。'],
    ['可以恢复不感兴趣的商品吗？', '可在商品卡片的三点菜单选择「不感兴趣」。到「个人中心 → 不感兴趣的商品」可恢复显示，原来的收藏关系一并恢复可见。'],
  ]],
  ['forum', '消息与账号', [
    ['在哪里看系统通知？', '在「消息」左侧点击通知，右侧可按交易、发布审核或系统消息查看，支持只看未读和全部标记已读。'],
    ['怎样管理会话？', '从商品详情或订单进入会话。Enter 发送，Shift+Enter 换行。多选删除只移除自己当前选中的历史，对方的记录仍可查看。'],
    ['在线状态怎样判断？', '打开校园平台页面后会定期发送心跳。关闭后网页尝试通知服务端，关闭通知丢失时 35 秒无心跳即离线。账号有其他标签页连接时仍视为在线。'],
    ['校园账号怎样激活？', '在登录页选择激活，填写在籍学号、一次性凭据、昵称和密码。审核员、管理员使用工作账号。'],
  ]],
  ['handshake', '交付与评价', [
    ['校内自提怎样核验？', '见面验货后，由买家出示订单中的动态或静态交接码。卖家可扫码、拍照识别或手输六位码。核验成功后由买家确认收货。'],
    ['快递配送怎样完成？', '买家下单时选择收货地址，卖家用寄件地址和物流单号发货。收寄信息随订单保存，修改地址簿会应用于之后的新操作。'],
    ['为什么可以看到旧商品内容？', '订单保留下单时的价格、成色、图片和交接信息。双方可按历史快照核对当时约定的内容。'],
    ['什么时候可以写评价？', '订单完成后，由该笔订单的买家在订单详情提交评分和评价。公开主页展示可见的成交评价。'],
  ]],
]
const tradeSteps = [
  ['发起交易', '确认商品、价格和交付方式。'],
  ['卖家接单', '双方在消息里约定交接或发货安排。'],
  ['完成交付', '自提核验交接码，快递填写物流信息。'],
  ['确认并评价', '买家确认收货后，可提交成交评价。'],
]
</script>

<template>
  <div class="heading-row"><h1>使用帮助</h1></div>
  <div class="help-contents">
    <div class="help-topics">
      <section v-for="[icon, title, questions] in topics" :key="title" class="form-card faq-block">
        <header><span class="notification-icon"><Icon :name="icon" /></span><h2>{{ title }}</h2></header>
        <details v-for="[question, answer] in questions" :key="question">
          <summary>{{ question }}</summary><p class="subtle">{{ answer }}</p>
        </details>
      </section>
      <section v-if="session.account?.kind !== 'MEMBER'" class="form-card faq-block">
        <header><span class="notification-icon"><Icon name="shield" /></span><h2>工作台</h2></header>
        <details><summary>怎样处理待审核商品？</summary><p class="subtle">在审核队列打开商品，核对图集、商品描述与交易方式，选择通过或退回。退回时填写可执行的修改意见。</p></details>
        <details v-if="session.account?.kind === 'ADMIN'"><summary>怎样调整权限和查找操作证据？</summary><p class="subtle">在「账号与权限」预演角色、成员或账号状态变更，确认影响范围后提交。审计记录可按内容或处理结果筛选。</p></details>
      </section>
    </div>
    <section class="form-card trade-guide">
      <h2>一笔交易的四步</h2>
      <ol>
        <li v-for="([label, explanation], index) in tradeSteps" :key="label">
          <span class="avatar">{{ index + 1 }}</span><div><strong>{{ label }}</strong><p class="subtle">{{ explanation }}</p></div>
        </li>
      </ol>
      <RouterLink v-if="session.account?.kind === 'MEMBER'" class="button primary" to="/market">去集市看看<Icon name="arrow_forward" /></RouterLink>
    </section>
  </div>
</template>

