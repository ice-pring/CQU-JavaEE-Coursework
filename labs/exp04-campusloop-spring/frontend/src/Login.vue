<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import Icon from './Icon.vue'
import CampusOrbit from './CampusOrbit.vue'
import { accountHome, api, readSession, readableError, session, signIn } from './api.js'
import { mountLoginMotion } from './login-motion.js'

const router = useRouter()
const portal = ref('campus')
const activating = ref(false)
const nickname = ref('')
const credential = ref('')
const username = ref('')
const password = ref('')
const visible = ref(false)
const busy = ref(false)
const error = ref('')
const scene = ref()
const canvas = ref()
const campus = computed(() => portal.value === 'campus')
// 四个快捷入口复用正式登录请求，演示开关由服务端会话接口提供。
const demoAccounts = [
  { account: '20240001', name: '苏晴', detail: '20240001', initial: '苏', portal: 'campus' },
  { account: '20240002', name: '林然', detail: '20240002', initial: '林', portal: 'campus' },
  { account: 'review', name: '审核员', detail: '审核工作台', initial: '审', portal: 'staff' },
  { account: 'admin', name: '管理员', detail: '平台管理控制台', initial: '管', portal: 'staff' },
]
let stopMotion
onMounted(() => { stopMotion = mountLoginMotion(scene.value, canvas.value) })
onUnmounted(() => stopMotion?.())

// 校园和工作账号页签共享同一个页面，切换时只清理右侧表单状态。
function switchPortal(next) {
  if ((portal.value === next && !activating.value) || busy.value) return
  activating.value = false
  portal.value = next
  username.value = password.value = error.value = ''
  visible.value = false
}

function toggleActivation() {
  activating.value = !activating.value
  username.value = password.value = nickname.value = credential.value = error.value = ''
  visible.value = false
}

async function activate() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!session.token) await readSession()
    await api('/auth/activate', { method: 'POST', body: {
      number: username.value.trim(), name: nickname.value.trim(), credential: credential.value.trim(), password: password.value,
    } })
    await readSession()
    await router.replace(accountHome())
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}

// 使用服务端最终返回的账号类型决定工作台，快捷登录也走这一流程。
async function submit(account = username.value, secret = password.value, target = portal.value) {
  if (busy.value) return
  error.value = ''
  busy.value = true
  try {
    if (!session.token) await readSession()
    await signIn({ username: account.trim(), password: secret, portal: target })
    await router.replace(accountHome())
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="login-layout" ref="scene">
    <div class="auth-atmosphere" aria-hidden="true"><canvas ref="canvas"></canvas></div>
    <div class="login-hero">
      <p class="login-eyebrow">让闲置，重新出发。</p>
      <h1>一件好物，<br />连接下一段校园日常。</h1>
      <p class="login-description">分享用过的喜欢，发现刚好的需要。<span class="login-campus-note"><br />使用校园账号，加入属于同学的好物循环。</span></p>
      <CampusOrbit animated />
    </div>
    <section class="login-card" aria-labelledby="login-title">
      <div class="segmented" aria-label="账号类型">
        <button type="button" :aria-pressed="campus" :disabled="busy" @click="switchPortal('campus')">
          <Icon name="person" /> 校园用户
        </button>
        <button type="button" :aria-pressed="!campus" :disabled="busy" @click="switchPortal('staff')">
          <Icon name="shield" /> 工作账号
        </button>
      </div>
      <h2 id="login-title">{{ activating ? '激活校园账号' : campus ? '欢迎回来，同学' : '进入工作台' }}</h2>
      <p class="login-instruction">{{ activating ? '使用在籍学号和学校发放的一次性凭据。' : campus ? '用学号登录，发现每个校区的闲置好物。' : '审核员与管理员使用专用账号登录。' }}</p>
      <form @submit.prevent="activating ? activate() : submit()">
        <label class="field"
          >{{ campus ? '学号' : '工作账号'
          }}<input
            v-model="username"
            :inputmode="campus ? 'numeric' : 'text'"
            required
            maxlength="40"
            autocomplete="username"
            :placeholder="campus ? '输入你的学号' : '输入审核或管理账号'"
        /></label>
        <template v-if="activating">
          <label class="field">昵称<input v-model="nickname" required maxlength="20" autocomplete="nickname" placeholder="输入昵称" /></label>
          <label class="field">一次性激活凭据<input v-model="credential" required maxlength="80" autocomplete="off" placeholder="输入激活凭据" /></label>
        </template>
        <label class="field"
          >密码<span class="password-field"
            ><input
              v-model="password"
              :type="visible ? 'text' : 'password'"
              :autocomplete="activating ? 'new-password' : 'current-password'"
              :minlength="activating ? 8 : 1"
              maxlength="72"
              required
              placeholder="输入密码" /><button
              type="button"
              class="icon-button"
              :aria-label="visible ? '隐藏密码' : '显示密码'"
              @click="visible = !visible"
            >
              <Icon :name="visible ? 'visibility_off' : 'visibility'" /></button></span
        ></label>
        <p v-if="error" class="notice" role="alert">{{ error }}</p>
        <button type="submit" class="button primary full" :disabled="busy">
          {{ busy ? '正在验证…' : activating ? '激活并进入' : '登录' }}<Icon name="arrow_forward" />
        </button>
      </form>
      <p v-if="campus" class="activation-link">
        <button class="text-action" type="button" :disabled="busy" @click="toggleActivation">
          {{ activating ? '返回学号登录' : '第一次来？激活校园账号' }}
        </button>
      </p>
      <p v-if="session.demo && activating" class="subtle">演示学号 20240005，凭据 Campus-20240005。</p>
      <div v-if="session.demo && !activating" class="demo-signin">
        <p>演示快捷登录</p>
        <div class="demo-accounts">
          <button v-for="demo in demoAccounts" :key="demo.account" type="button" :disabled="busy"
            @click="submit(demo.account, 'Demo123!', demo.portal)">
            <span class="avatar">{{ demo.initial }}</span>
            <span><strong>{{ demo.name }}</strong><small>{{ demo.detail }}</small></span>
          </button>
        </div>
      </div>
    </section>
  </section>
</template>
