# 校外调用词元计划 API

2026-11-19，基于 v0.15.0（`704bca9`）和科大网络信息中心公开资料。

0.17.0 起可在统一的「任务与图片识别」页面导入个人项目密钥、查询获授权的模型。控制台登录和模型调用都需要能连通学校的相应服务。[学校个人申请流程](https://llm.ustc.edu.cn/guide/application/) · [模型接口](https://llm.ustc.edu.cn/guide/api-usage/)

## 结论

校外使用蜗壳日程的词元计划文字识别或图片识别，可以在 Android 上通过学校的 iWAN 客户端登录校园网隧道，然后在应用内使用原有模型地址、项目密钥和已获授权的模型名称。模型平台给出的 OpenAI 兼容基础地址是 `https://api.llm.ustc.edu.cn/v1`。[模型平台的校外接入说明](https://llm.ustc.edu.cn/) · [平台入门指南](https://llm.ustc.edu.cn/guide/getting-started/) · [iWAN 客户端说明](https://email.ustc.edu.cn/notice/iwan/)

本次保留现有网络实现。公开资料只足以确认 WebVPN 的交互式网页访问能力，尚不足以实现一个能承诺所有应用 API 请求经由 WebVPN 的开关。[网络信息中心 VPN 说明](https://ustcnet.ustc.edu.cn/2015/0127/c40953a718108/page.htm)

## 判断依据

- 学校介绍的 WebVPN 流程是在浏览器打开入口、完成统一身份认证，再从门户选择协议和目标地址。可公开查到的说明没有给出供移动应用后台使用的正向代理地址、SDK 或会话续期协议。[WebVPN 入口](https://wvpn.ustc.edu.cn/) · [校外访问校内资源的方法](https://ustc-bj.ustc.edu.cn/2021/0127/c34609a608865/page.htm)
- 文字识别和图片识别 发起带模型鉴权头的 HTTPS POST，校园业务维护各站点的 Cookie 和重定向，邮件另用 TLS 套接字。WebView 建立的门户会话不会改变这些连接使用的 Android 网络路由。[模型请求实现](../../core/triage/src/main/kotlin/cn/edu/ustc/scheduler/triage/JsonHttp.kt) · [校园 HTTP 客户端](../../core/campus/src/main/kotlin/cn/edu/ustc/scheduler/campus/CampusHttp.kt) · [邮件客户端](../../core/mail/src/main/kotlin/cn/edu/ustc/scheduler/mail/MailClient.kt)
- 将模型基础地址替换成门户首页不能建立隧道。发布应用内代理前，需要校方提供受支持的程序化接入方式，并确认目标域范围、模型鉴权头转发、会话到期处理及后台连接能力。本次调研只查阅公开资料和现有源码，未使用校园账号、模型密钥或受保护接口做联调。
