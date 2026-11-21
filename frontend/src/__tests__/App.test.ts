import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import App from '../App.vue'

describe('App', () => {
  it('shows the product title and development service addresses', () => {
    const wrapper = mount(App)

    expect(wrapper.find('h1').text()).toBe('课程知识点智能答疑')
    expect(wrapper.text()).toContain('基础开发环境已就绪')
    expect(wrapper.findAll('.service-card')).toHaveLength(3)
  })
})
