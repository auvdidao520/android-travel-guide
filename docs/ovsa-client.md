# Android Java OVSA 行程网络模块（Issue #9）

原生对话页通过 `ovsaItineraryUrl` Gradle 属性接收完整行程端点，没有内置凭证。如果未配置端点，界面只明确显示本地示例。在已配置模式下，请求失败不会偷偷回退示例。要发真实请求，先从出行选三个有原始 ID 的地点，再输入行程偏好。

## 页面接线

- Release 使用 `OvsaClient.forHttps("https://你的服务域名/api/itinerary")`。客户端不关闭 TLS、不跟随重定向；目前 Node bridge 只绑定 loopback。如后续上线，要在授权的独立实例前配置经审查的 HTTPS 网关、认证与限流，避免让公共用户共享同一个 OVSA 会话。本模块不代为部署。
- Debug 可用 `OvsaClient.forDemo("http://10.0.2.2:8789/api/itinerary", true)` 对接标准模拟器；USB 真机先执行 `adb reverse tcp:8789 tcp:8789`，然后使用 `http://127.0.0.1:8789/api/itinerary`。第二个参数应传编译期的调试标志。仅 debug manifest 为这三个显式地址放行明文，不要把 `usesCleartextTraffic="true"` 写入正式清单。确认主清单已有 `INTERNET` 权限。
- 页面点击后由后台执行器调用 `client.plan(pois)` 或 `client.plan(pois, preferences)`，然后把结果切回主线程。处理 `OvsaClient.Failure.problem`（无效请求、并发忙、超时、不可用、无效响应、其他 HTTP 错误），用户主动点击才重试。不要展示服务端原始报错。页面销毁后避免渲染过期回应；客户端是阻塞式 API，页面负责协程/执行器与生命周期。
- `OvsaClient.Poi` 接收地图 SDK 原始 ID 和名称。选点时传整对信息，不要只拿名称再哈希或临时编号；同名地点可以共存。地图样例保留 `demo:` 前缀。没有合法原始 ID 的地点先回到地图刷新，不偷偷更改 ID。必须正好选三个不同 ID，按响应的 `placeId` 关联本地 POI 详细信息；不要假设模型保留传入顺序。

## 可选偏好

项目自带的 `server/` 已支持可选 `preferences`。请用本分支的服务端与 App 匹配，不要把带偏好的新客户端接到旧服务。旧服务严格拒绝未知字段，客户端不能静默去掉偏好后重试。无偏好继续发送原样 `{"places":[...]}`；有偏好只新增长度上限 120 的字符串字段，按数据传给模型，要求仅影响本次行程，无执行工具权限。仍只发公开地点和非敏感测试偏好。带偏好的客户端不声称模型已实际按偏好规划，真实模型联调另验收。

## 离线核查

准备 Maven Central 的 [JSON-java 20240303 测试 JAR](https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar)（仅 JVM 测试，不能打入 APK），加上 JDK 17+；Node 联合测试使用 Node 22+。运行：

```bash
bash tools/ovsa-client/check.sh /path/to/json-20240303.jar
bash tools/ovsa-client/check.sh /path/to/json-20240303.jar /absolute/path/to/original/server
CHECK_OVSA_PREFERENCES=1 bash tools/ovsa-client/check.sh /path/to/json-20240303.jar /absolute/path/to/patched/server
```

覆盖错误状态、超时、大小、重定向、身份 ID 与偏好、坏响应。联合测试启动真实项目桥，在回环地址把实际 Java POST 转成 External Connector 事件，再用固定回复核对一路回程；不是 Android 实机或真实模型联调。
