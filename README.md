# 作业雷达

个人工具 App：监听 QQ 群通知，把当天的群消息交给 GLM 抽取成一份作业清单，家长/学生只看清单，不用翻群。

## 功能

- **作业清单**：每个群的作业合并为最终状态（布置/修改/取消自动归并），支持手动确认
- **记录**：当天收到的全部原始消息，可查看、修改、删除、手动补录；改动后自动重新整理该群清单
- **调试**：粘贴消息样本立即抽取，不用等真实群消息
- **设置**：API Key / 接口地址 / 模型名，内置「测试连接」，支持自定义处理规则（追加到提示词末尾、优先级最高）
- **帮助**：内置免费配置教程（注册、实名、创建 Key、常见报错）

## 技术要点

- Kotlin + Compose + Room + WorkManager，零第三方网络依赖（HttpURLConnection 直连）
- 通知监听只负责落库，抽取由轮询触发，进程被杀不影响链路
- 全量重整模式：每次把当天全部消息发给模型，要完整清单（替换式入库，已确认状态不丢）
- GLM 强制思考模型（GLM-5.3 系列等）自动改用 `reasoning_effort`，遇 1210 自动适配
- 单元测试覆盖网络层请求参数（本地假服务），`gradle :app:testDebugUnitTest`

## 构建

需要 JDK 17+、Android SDK、Gradle 8.14（图标 PNG 由 `scripts/gen_icons.py` 在构建前生成）：

```
python3 scripts/gen_icons.py <图标源图.jpg>
gradle :app:assembleDebug
```

推送 main 或打 `v*` 标签时，GitHub Actions 会自动跑测试、编译并发布 APK。

## 使用

设置页填入智谱 API Key（`glm-4.7-flash` 长期免费），授予「通知使用权」，其余自动。
