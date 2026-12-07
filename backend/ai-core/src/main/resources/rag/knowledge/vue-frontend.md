# Vue 3 前端：响应式、路由守卫与接口调用

## Vue 3 响应式 ref、reactive 与 computed

Vue 3 用 Proxy 实现响应式。ref 包装任意值，在脚本中通过 .value 读写，模板中自动解包；reactive 只能用于对象，直接解构会丢失响应式，需要用 toRefs。computed 基于依赖缓存结果，依赖不变时不会重新计算，适合派生数据；watch 用于在数据变化时执行副作用，例如发请求。把派生数据写成 watch 加手动赋值，容易出现状态不同步。

## 组件通信：props、emit 与 Pinia

父组件通过 props 向子组件传数据，子组件不应直接修改 props，而是通过 emit 通知父组件修改，这就是单向数据流。跨多层组件可以用 provide 和 inject。多个页面共享的状态（如当前登录用户）适合放在 Pinia store 中，store 里的 action 可以封装接口调用。全局状态放得太多会让数据来源难以追踪。

## Vue Router 导航守卫与登录态

router.beforeEach 全局前置守卫可以在进入页面前检查是否已登录，未登录时重定向到登录页并记住原目标地址。路由的 meta 字段可标记哪些页面需要登录或特定角色。前端守卫只改善用户体验，用户可以绕过前端直接调用接口，因此权限必须由后端校验。刷新页面后内存中的状态会丢失，登录态需要从本地存储或接口恢复。

## axios 拦截器统一携带 Token 与错误处理

axios 请求拦截器可以统一在请求头加上 Authorization: Bearer 令牌，响应拦截器统一处理业务错误码和 HTTP 状态：收到 401 时清除本地令牌并跳转登录页，其他错误统一提示。多个请求同时遇到令牌过期时，应只发起一次刷新，其余请求排队等待，避免重复刷新。拦截器里不要吞掉错误，调用方仍需要知道请求失败以恢复按钮和加载状态。

### 跨域 CORS、预检请求与开发代理

浏览器同源策略限制页面读取不同协议、域名或端口的响应。CORS 由服务端返回 Access-Control-Allow-Origin 等响应头声明允许的来源；带自定义请求头或非简单方法的请求会先发送 OPTIONS 预检。开发时 Vite 的 proxy 让浏览器请求同源的开发服务器，由它转发到后端，它只在开发环境生效；生产环境常用 Nginx 把前端和接口放在同一域名下。跨域是浏览器限制，服务器之间调用不受影响。

### 组件生命周期与异步请求竞态

组合式 API 中常在 onMounted 发起首屏请求，在 onUnmounted 清理定时器和事件监听。快速切换筛选条件时，先发出的慢请求可能后返回并覆盖新结果，可以记录请求序号只采纳最新响应，或用 AbortController 取消旧请求。轮询任务状态时，页面离开后必须停止轮询，否则会持续占用资源并在已卸载的组件上更新状态。

## 参考来源

- [Vue 响应式基础](https://vuejs.org/guide/essentials/reactivity-fundamentals.html)
- [Vue Router 导航守卫](https://router.vuejs.org/guide/advanced/navigation-guards.html)
- [MDN：跨源资源共享 CORS](https://developer.mozilla.org/en-US/docs/Web/HTTP/CORS)
