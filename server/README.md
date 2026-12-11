# Android 课设：OVSA 行程 Connector

这个目录是独立的 Node.js 服务，和安卓页面、地图 POI 数据源解耦。无需第三方 npm 包，Node.js 22+。这是**协议与本地 HTTP 合同已验证，独立 OVSA 实例联调尚未完成**的版本。测试中的上游回复是夹具，不代表已调用真实模型。

[地图草案合同](./plan-trip-contract.md) 和执行入口随独立包发放，可单独导入；尚未在 OVSA Worker 中注册，不改变下列旧接口请求流。

## 请求流

```
Android → POST /api/itinerary → 校验三个地点
        → OVSA External Connector 0.2 的 message.created
        → OVSA 模型回复 message.reply，关联原 message_id
        → 校验三个停留点、两段交通和提示 → HTTP JSON
```

依据 [OVSA External Connector](https://github.com/volcengine/OpenViking/blob/a5f620344d597c852776e7b8a970de35e759bb5a/superagent/docs/external-connector.md)、[0.2 协议](https://github.com/volcengine/OpenViking/blob/a5f620344d597c852776e7b8a970de35e759bb5a/superagent/docs/connector-protocol.md) 和 [上游的外部 Connector 夹具](https://github.com/volcengine/OpenViking/blob/a5f620344d597c852776e7b8a970de35e759bb5a/superagent/packages/daemon/test/external-connector-fixture.mjs)。OVSA 的 [Daemon HTTP](https://github.com/volcengine/OpenViking/blob/a5f620344d597c852776e7b8a970de35e759bb5a/superagent/packages/daemon/src/http-api.mjs) 仅提供本地观察与健康查询，不能调用模型。本目录的 HTTP 是本项目自己提供的，并非 OVSA 原生接口。

## 合约与样例

`POST http://127.0.0.1:8789/api/itinerary`，`Content-Type: application/json`，请求最多 8 KiB。

```json
{"places":[{"id":"west-lake","name":"西湖"},{"id":"lingyin","name":"灵隐寺"},{"id":"longjing","name":"龙井村"}]}
```

正好三个不同 ID。不带偏好仍使用原请求；也可附带可选字段 `"preferences":"下午出发，少走路"`（长度 1–120、不得全为空白、不得包含控制字符）作为本次行程偏好。不要提交私人资料。以下只是成功**形状示例**，不是实测模型输出，也不是交通或开门时间承诺。实际顺序以响应为准。

```json
{
  "stops": [
    {"placeId":"lingyin","arrival":"09:00","departure":"10:30"},
    {"placeId":"longjing","arrival":"11:00","departure":"13:30"},
    {"placeId":"west-lake","arrival":"14:30","departure":"16:00"}
  ],
  "legs": [
    {"fromPlaceId":"lingyin","toPlaceId":"longjing","mode":"publicTransit","minutes":25},
    {"fromPlaceId":"longjing","toPlaceId":"west-lake","mode":"taxi","minutes":30}
  ],
  "tips": ["出发前查景点开放时间"]
}
```

目标 ID 不得新增、重复或漏掉；同行程采用本地时间，同一天。两段交通连接相邻站点、耗时必须是正整数且在行程间隔内。合法交通方式为 `walk`、`publicTransit`、`taxi`。车辆通行、开放时间以及交通数据的真实性需要后续地图源核验；本 adapter 校验结构和时序，不验证地图事实。

错误响应统一为 `{"error":"code"}`。常见状态：400 输入不合格、413 请求体太大、415 媒体类型错误、429 有行程正在计算、502 上游拒绝或回复不符合合约、503 Connector 暂停/停止、504 超过 45 秒。没有假成功或固定示例作为后备。协议断开或重启时，不重放挂起的 HTTP 请求；Android 可由用户选择再试。端口只在 OVSA 发出 `start` 后监听；`GET /health` 只表明此 Connector 已经开始服务，不能证明上游模型正常。

Android 取消、HTTP 客户端断开或离开页面，并不取消已发给 OVSA 的请求。断开后不继续持有 HTTP 响应，但行程占用仍保留到同一条请求回复、发送失败、原来的 45 秒超时或 Connector 停止；期间再次提交返回 `429 itinerary_busy`。这个超时只是释放本地占用，不是 OVSA 已取消的确认。过期回复不能结束下一条请求。

OVSA 协议行超过 64,000 个 UTF-16 代码单元时不会执行。可在诊断上限（128 Ki 个代码单元）内解析并确认是当前行程回包的，立即返回 HTTP `502 ovsa_reply_too_large`；其他超长协议行不会结束当前行程。无法确认归属时，仍按原回包或超时规则处理。

## 新接口：返回可编辑草案

`POST /api/plan-trip` 接收 [地图草案请求](./plan-trip-contract.md) 中的字段，只供本机已启动的 External Connector 使用；旧的 `POST /api/itinerary` 保持文字回复和原 JSON。新请求使用同一调度槽，与旧请求互斥。服务为草案创建独立版本，仅接收发给原 `message_id` 的 `map-draft.json` 原生文件回包。客户端请求体不能传文件路径。

Connector 只读 OVSA 自己在 `tempDir/outbox/upload-*/` 生成的发送快照（16 KiB 上限），检查版本、原请求的地点和访问锁定，不转发文件路径或未经验证的工单 ID。可返回站点及 `pending` / `unavailable` 的邻接路段；文件里的 `ready`、几何或用时一律不接收；可选的可信道路数据由 Connector 单独查询。无效或过期回包不会替下一条请求交付结果。

默认仍为单次 HTTP 等待，也可用本页下方的异步回执。默认回执不能证明已经派工；如宿主接上原生里程碑，可从回执读到已确认的派工阶段。接口没有对外暴露，也不新增登录。

## 测试和独立部署

下方命令在源码仓库的 server 目录运行。若使用 CI 下载包，直接在解压后的目录运行 node --test 或 npm test，无需再切换到 server。下载包包含本地 HTTP、输入合同、规划工具与高德响应解析自检；这些用例均不要求凭证，也不调用真实模型或高德。

```powershell
cd server
node --test
```

有后端改动的 PR 会在 Node.js 22 和 24 上分别运行 `Travel backend` 合约测试，并复用现有 [Java 客户端合同测试](../docs/ovsa-client.md) 把当前分支的 `OvsaClient` 连到真实的本机 Node HTTP 服务，验证三个地点、中文偏好和行程响应。三项通过后产出 `travel-ovsa-connector` 下载包，供独立实例联调，不自动部署。测试从独立暂存目录运行协议握手和草案执行入口；打包只复制所需源码和文档，不读取部署配置。测试会打开真实的回环 HTTP 端口并验证客户端断开，但上游仍使用固定测试响应，不代替真机、高德或真实模型验收。

另外可通过本地 OpenViking 源码副本复核协议互操作。以本页注明的提交为基准，不读取配置或凭证。下列命令仅加载官方 `ConnectorProcess`，启动真实的课程子进程，在本机随机端口跑一条请求后用固定响应检查往返。这不是模型联调。

```powershell
node check-ovsa-interop.mjs C:/absolute/path/openviking
```

### 原生 Worker 派工和文件回传探针（#39）

`node server/check-ovsa-task.mjs /path/to/openviking` 使用固定上游提交
[`20011d8`](https://github.com/volcengine/OpenViking/commit/20011d8db4f3ffba82ffe31d7f4657b3b5c63569)
的 `ConnectorProcess`、`ActionService`、`TaskManager` 和 SQLite：通过实际回环 HTTP 启动规划请求、创建原生 Task、拒绝重复占用和 Worker 直接发送、运行结构化 `plan_trip`、用原生 Worker 权限报一个本地草案文件、再由 Router 沿原消息回传并结清报告。
探针只使用临时目录；Router 决策、Worker 提议和道路查询由测试预设，Connector 和 HTTP 收件运行真实代码。此回归不证明线上 Worker 已注册工具、安卓已显示草案或地图已接入真正的路网。
CI 安装固定源码的依赖（禁用安装脚本），不会运行实际的模型、启动钉钉或读取部署配置。

### 原生 MCP 上的行程工具（宿主预览）

`node server/check-ovsa-task.mjs /path/to/openviking --async --worker-tool` 在临时 OVSA 宿主里把 `withPlanTripWorker` 接到官方 `startActionApi`，让官方 MCP 子进程发现并调用 `plan_trip`。代替模型的测试客户端只传站点顺序、交通方式和备注。适配器从原生 Worker 的本轮身份、工单及原始 Connector 事件绑定地点和版本，不读模型正文里的身份，不接受模型提供的坐标、工单号或输出路径。只给有原始草案请求的一轮 Worker 暴露；Router、无草案的 Worker 和结束后的 Worker 均不可用。生成的文件不会覆盖已有产物，后续仍由原生 `task_report` 和 `reply_message` 回到原请求。

这是 Linux 测试宿主的集成入口，不是 OVSA 生产安装脚本。仅配置 `externalConnectors` 不会给现有 Worker 注册该工具；当前固定的上游版本没有用于这个目的的 Connector 注册项。不得把此回归当成生产 Worker 已启用、真实模型已执行或高德路线已验证。若沙箱禁止 Unix socket，可将 `--worker-tool` 换成 `--worker-tool-local` 测试相同的宿主调用，但它不验证 MCP 子进程。Worker 文件只含所选站点；道路数据只能由 Connector 按下节协议补充。

若要真实联调，使用一个有授权的**独立课程 OVSA 实例**，带独立数据目录、工作目录和模型配置；不要附加到日常聊天或生产实例。OVSA 对话状态归实例管理，本 HTTP adapter 不存用户会话，但不声称 OVSA 不记录请求。仅发送公开示例 POI，勿使用真实用户信息。HTTP 仅绑 `127.0.0.1`，没有面向多用户的认证，不要公网暴露。

将以下配置对象中的对应字段合并到专用实例的配置中。 `connectors` 如有其它课程渠道，保留现有值并追加 `travel-planner`。保留专用实例原 `channel`；本实现只接收行程请求的回复，不支持主动通知。Ark / Volc runtime 按上游文档不支持外部 Connector。

```json
{
  "externalConnectors": [
    {
      "id": "travel-planner",
      "command": "C:/absolute/path/node.exe",
      "args": ["D:/absolute/path/server/main.mjs", "8789"]
    }
  ]
}
```

无需在 APK、源码、参数或公开仓库写入令牌。按独立实例部署方式启动后检查端口。真机 USB 调试可用 `adb reverse tcp:8789 tcp:8789` 后以 `127.0.0.1:8789` 访问主机；标准 Android Emulator 可使用 `10.0.2.2:8789`，仅在开发构建对该目标按需启用明文 HTTP。单独运行 `node main.mjs` 只会等待 OVSA 的协议握手，不会代替 OVSA。

专用实例真正完成验收的标准：由 Android 或 PowerShell 发送上述 3 个 POI、在独立实例观察其处理、确认收到合法 HTTP 200；停止实例后应该不再成功。当前未进行这项验证。

### 原生派工里程碑（宿主预览）

预览宿主把 `observeTripMilestones` 接到现有 OVSA `TaskManager.recordActivity` 回调，通过原生 Connector 进程发送内部 `travel.task_progress` 动作。只有已保存的原始行程事件能绑定到该 Task。创建阶段来自原生入库事件；开始阶段来自调度器进入 Worker 执行轮，不代表模型进程已启动成功、已开始生成或仍在运行。本动作不是模型工具，也没有 HTTP 写入口。宿主不接入时不会显示派工阶段，通知失败不阻塞本来的草案回传。

持原回执发 `GET /api/plan-trip/status` 时，等待中的 HTTP 202 **可选**带回 `X-Travel-Native-Task: t1 created` 或 `t1 started`（`t1` 为示例）。不修改原 JSON 或初始 POST，旧版客户端可以继续使用。错误回执、原请求结束后和无有效里程碑时不返回该头。重复、迟到及旧请求不能回退或串到新请求。Android 此版尚未显示该字段；也不提供实时百分比、取消状态或跨重启恢复。

同一观察者还转发原生工单的**最终失败**：宿主在 `task.reported`（`state=failed`）且工单行已为 `failed` 时，经同一内部动作发 `state=failed`，绑定原消息、工单和版本，不带 Worker 内部错误详情。Connector 据此把原回执结束为 `502 plan_trip_failed`（与明确拒绝的 `plan_trip_unavailable` 区分，手机提示暂时不可用）并立即释放派工槽，下一单可进入；已取消的回执保持 `410`，已收到合法草案的请求不受影响。单轮临时失败会在 TaskManager 内重试或换运行时，不发此通知——`task.turn_completed` 在重试判定之前触发，不能用作最终失败信号。宿主不接入观察者时，最终失败仍只能等原回执超时。用 `node server/check-ovsa-task.mjs /path/to/openviking --async --worker-tool --failure-fixture` 验证临时失败重试不提前结束、永久失败及时结束并释放槽位。

同一观察者还转发所有者在 Vika 端**停止工单**：宿主在 `task.ended`（`status=stopped`）且工单行已为 `stopped` 时，经同一内部动作发 `state=stopped`，绑定原消息、工单和版本，不带停止原因；已启动与未启动（仍排队）的工单都适用。Connector 据此把原回执结束为 `502 plan_trip_stopped`（与无法规划、损坏回包区分，手机提示「此行程已停止」且不引导重试）并立即释放派工槽，下一单可进入，不再等总时限。临时重试、其他工单的停止、错误消息/版本不结束当前回执；手机端「只取消等待」仍保持 `410`，由原生停止排水释放槽位；已成功交付或已接受待补路的草案不被晚到停止覆盖。用 `node server/check-ovsa-task.mjs /path/to/openviking --async --worker-tool --stopped-fixture` 验证真实 `task_stop` 后回执及时结束并释放槽位、无关工单停止不影响。

### Asynchronous map-draft receipt (local preview)

Use this optional transport only with the native map-draft Connector. Generate
**32 cryptographically random bytes** locally and encode them as unpadded
base64url. Send the same JSON to `POST /api/plan-trip` plus
`Prefer: respond-async` and `Authorization: Bearer <receipt>`. Send the receipt
only in this header; never put it in an address, prompt, analytics event or log.

- `202 {"state":"awaiting_reply"}` means the bridge has accepted the request. It
  does **not** mean the Router created a task, the worker started or a route exists.
- `GET /api/plan-trip/status` with the same authorization returns 202 until the
  original native message has a valid map draft. Respect the 2-second
  `Retry-After` hint. A valid draft returns 200 with
  `{"draft":...}`, the same shape as the blocking endpoint.
- Resending the same validated request and receipt while it is known does not
  emit another event, even if the first HTTP connection was lost. Changing the
  request under the same receipt is a 409. A different receipt needs the shared
  dispatch slot; 429 asks the caller to wait.
- Default asynchronous deadline: 5 minutes. Timeout (504) is a limit on waiting,
  **not** upstream cancellation. Terminal receipts stay in memory for 10 minutes
  (max 32 receipts). Missing, expired and post-restart receipts all give 404.
  Do not automatically resubmit an unknown result as a fresh request.
- Existing blocking clients remain on the 45-second contract. This receipt
  gives access to **one result**, not a substitute for account authentication
  or a shared release gateway. The optional native milestone header does not
  require any change to existing clients.

### 放弃异步行程回执（后端合同）

持同一 Bearer 回执发 `DELETE /api/plan-trip/status` 可放弃等待中的草案。
首次和重复取消均返回 `200 {"state":"cancelled"}`；之后原回执的 GET 和原请求重试返回
`410 {"error":"trip_receipt_cancelled"}`。未知或无权限回执返回 404；已经有其他终态的回执返回
409，原结果保留。正常 GET、没有主动取消的旧客户端及阻塞接口保持不变。

这不是停止原生 Vika 工单。原生文件回包尚未通过校验时，即使已取消，原派工槽也只在有效回包
或原始等待截止时释放，期间新请求返回 429。已经收到合法草案、仅在补道路的请求，则取消
Connector 内的查询并释放槽位。取消后的路线或草案不会回到旧回执，也不会覆盖之后的请求。
如其他终态，取消状态最多保留 10 分钟，只在原 Connector 进程内有效。
用 `node server/check-ovsa-task.mjs /path/to/openviking --async --worker-tool --cancel-fixture`
验证原生工单继续执行、重叠派工被拒及迟到产物不会回填。

### 返回道路数据（可选的新客户端合同）

仅在异步 POST 上加 `X-Travel-Route-Evidence: amap-v5`。重试同一个请求时保留这个头；
同一回执不能切换版本（409）。GET 只带原 Bearer 回执，不需要重复加头。旧客户端不加头，
保持原来的站点与 `pending` / `unavailable` 结构，不会读到新增路段字段。

启用后，Connector 只对原请求、相同草案版本及已收到 `started` 的原生工单查询道路。
Worker 仍只调用一次 `plan_trip`，不会接触道路服务的 Key，也不能在文件里自报道路。
有路段时，`draft.legs[]` 的 `ready` 包含 `geometry: [[经度, 纬度], ...]`（GCJ‑02）和
`durationSeconds`（估算秒数）。步行用高德 walking；打车用 driving 估算道路行驶，不包含等车或计价；
公交暂不查询，保留站点而不画驾车替代线。接口不保证通行，不会保存或开始导航。

部署时可仅在 Connector 进程设置 `TRAVEL_AMAP_WEB_KEY`（[高德 Web 服务路径规划 2.0](https://lbs.amap.com/api/webservice/guide/api/newroute)）。
不配置不会访问高德，仍收到站点草案。仅发送该段起终点坐标与查询方式，不发送用户文字、工单号、回执或消息；
不转发供应商错误或 Key。并行最多两段，各等待最多 4 秒；失败、超过 16 KiB 响应预算或几何有缺口的段不补直线。
Connector 先确认已接收合法草案，异步 HTTP 回执仍为 202，直到道路查询完成。
本地请求过期或通过同一 stdin 收到停止会中止道路查询，迟到结果不会覆盖新的回执。生产配置、配额和真高德请求尚未验证。
`node server/check-ovsa-task.mjs /path/to/openviking --async --worker-tool --road-fixture` 用固定供应商响应验证新合同，不访问高德。
