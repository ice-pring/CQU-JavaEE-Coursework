import { expect, test } from '@playwright/test'

const feed = {
  items: [],
  terms: [],
  total: 0,
  page: 1,
  size: 10,
  totalPages: 1,
}

const highlights = {
  hotTerms: [],
  upcomingEvents: [],
  channelCounts: {},
  totalArticles: 0,
  totalMergedAliases: 0,
  totalAttachments: 0,
  totalCachedImages: 0,
}

test.beforeEach(async ({ page }) => {
  await page.route('**/api/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    let data

    if (path === '/api/auth/session') {
      data = {
        authenticated: false,
        username: '',
        displayName: '',
        role: '',
        unreadAlerts: 0,
        csrfHeader: 'X-CSRF-TOKEN',
        csrfToken: 'ui-test-token',
      }
    } else if (path === '/api/articles') {
      data = feed
    } else if (path === '/api/articles/highlights') {
      data = highlights
    } else if (path === '/api/sources/public') {
      data = []
    } else if (path === '/api/articles/suggest') {
      data = { terms: [], articles: [] }
    } else {
      await route.fulfill({
        status: 404,
        contentType: 'application/json',
        body: JSON.stringify({ message: `Unexpected API request: ${path}` }),
      })
      return
    }

    await route.fulfill({ json: data })
  })

  await page.goto('/')
})

test('renders the home page using isolated API fixtures', async ({ page }) => {
  await expect(page.getByRole('heading', { name: '重 大 脉 动' })).toBeVisible()
  await expect(page.getByRole('group', { name: '主页视觉风格与深浅色切换' })).toBeVisible()
})

test('opens the shortcut guide and closes it with Escape', async ({ page }) => {
  await page.keyboard.press('?')

  const dialog = page.getByRole('dialog', { name: 'CQU Pulse 键盘快捷键指南' })
  await expect(dialog).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
})

test('opens the command palette and filters navigation actions', async ({ page }) => {
  await page.keyboard.press('Control+k')

  const dialog = page.getByRole('dialog', { name: 'CQU Pulse 全局命令与搜索面板' })
  await expect(dialog).toBeVisible()
  await dialog.locator('input.cmd-input').fill('insights')
  await expect(dialog.getByRole('button', { name: /前往校园数据洞察/ })).toBeVisible()
})

test('switches the home skin and fits a mobile viewport', async ({ page }) => {
  const switcher = page.getByRole('group', { name: '主页视觉风格与深浅色切换' })
  await switcher.getByRole('button', { name: '卡片版' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-skin', 'modern')

  await page.setViewportSize({ width: 390, height: 844 })
  const widths = await page.evaluate(() => ({
    document: document.documentElement.scrollWidth,
    viewport: document.documentElement.clientWidth,
  }))
  expect(widths.document).toBeLessThanOrEqual(widths.viewport)
})
