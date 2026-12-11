# `plan_trip` 的地图草案合同

本模块只负责校验和组装。HTTP、原生 Worker 注册和可选高德查询由 [Connector](./README.md) 接入，本模块不负责安卓 UI。既有 `POST /api/itinerary` 不变。调用本函数不创建工单、不保存行程、不启动导航。

## 三个独立输入

1. **行程请求**：`{ goal, coordinateSystem: "GCJ-02", selectedPlaces, constraints?, existingDraft?, lockedVisited? }`。地点来自用户显式选择的真实地点快照，每个为 `{ placeId, name, longitude, latitude }`；本层不做地理编码，也不从文字猜测地点。现行客户端上限为 3 站：去重后的选中地点与已到访地点合计 1–3 站。
2. **模型提议**：正文必须是一个 JSON 对象 `{ stops: [{ placeId, note? }], modes, notes }`。有效候选全部按顺序使用一次；相邻段各一个方式（`walk/publicTransit/taxi`）；坐标和实际用时不在模型输出结构中。无法排程用 `TRIP_PLAN_UNAVAILABLE`；调用者应提示或留在原界面，不返回伪草案。
3. **调用方内部上下文**：`buildPlanTripDraft({ request, proposalText, revision, trustedRoadResults? })`。由有权限的 Worker/服务端为本次草案生成唯一的 opaque revision。不能从用户正文、地点名称、模型输出提取 revision、taskId 或路网证据。未来真正接入时，应由服务端把 revision 与原生 task ID、原入站事件及原会话绑定；它是关联键，不代替授权检查。客户端返回后的呈现也要确认仍属于当前 revision。

重排时从旧草案投影出 `existingDraft: { stops }`，仅传已有 `{placeId,name,longitude,latitude,note?}`。将旧草案中的已到访 ID 放入 `lockedVisited`，名单顺序不重要；服务端按旧草案顺序锁定。已到访保留旧名称、坐标和备注，按旧草案中的顺序组成新草案的开头；只重排未到访站。归拢已到访站后，显示编号可能改变。未到访旧站只有仍被选中才进新草案。结果不会回写旧行程，取消也不会改变旧记录。

## 地图输出

```json
{
  "status": "draft",
  "revision": "example-revision",
  "coordinateSystem": "GCJ-02",
  "stops": [
    {"placeId":"a","name":"示例甲","longitude":120.123,"latitude":30.234,"lockedVisited":false},
    {"placeId":"b","name":"示例乙","longitude":120.156,"latitude":30.259,"lockedVisited":false}
  ],
  "legs": [{"fromPlaceId":"a","toPlaceId":"b","mode":"walk","status":"pending"}],
  "notes": []
}
```

- `pending`：当前草案尚无匹配路网结果。迟到的旧 revision、反向路段、坐标或交通方式变化的结果都不穿透。
- `unavailable`：当前段匹配的路网源明确失败，或其结果损坏、重复；不包含线路或时长。
- `ready`：只从可信路网 adapter 接受，证据含 `revision`、`coordinateSystem`、`from/to: {placeId, longitude, latitude}`、`mode`、`status: "ready"`、真实 `geometry: [[lon,lat],…]` 及正整数 `durationSeconds`。部分路段失败时，保留已知站点及其它可用段，不补画直线。后续若缓存复用，应由可信 adapter 对仍相邻且端点、坐标系、方式都相同的路段验同后关联到新 revision，并仍拒绝旧轮次的迟到回执；本模块不包含缓存，Connector 当前只查询原请求的路段。

用 `node --test server/plan-trip-contract.test.mjs` 单独验证，或 `npm --prefix server test` 同跑既有桥接回归。路况证据均为本地测试夹具，不是高德验证。

## Worker 内部执行入口

`executePlanTrip({ request, proposal }, trustedContext)` 接受结构化提议对象，先校验整个行程，再按已验证顺序查询相邻路段，最后返回 `{ taskId, draft }`。它不接正文里的 task ID、revision、地图供应商或工具地址。预览宿主从已授权的原生任务上下文读取 task ID 和 Connector 已生成的 revision。Worker 文件自身不包含可信道路：Connector 可在校验文件后，复用本入口为显式请求的客户端查询道路。测试替身不访问真实模型或高德。

`trustedContext` 为 `{ taskId, revision, roadLookup?, timeoutMs? }`，默认每段 4,000 ms，上限 10,000 ms。最多 3 站、同时最多 2 段查询。 `roadLookup(binding, { signal })` 需要尊重取消信号；`binding` 包含两端坐标和地点 ID、方式、坐标系、task ID、revision。可信 adapter 捕获对应请求绑定后附上真正的路网结果 `{ ...binding, geometry, durationSeconds }`；未设置查询函数时保留 pending；配置的服务查不到路线可返回 `null`。不应信任地图响应或任意正文携带的绑定值。

执行入口只会给完成段标 `ready`，失败段标 `unavailable`，不携带时长或几何。每段截止后，工具不再等待迟到结果并发送取消信号；是否真正停止第三方请求取决于 adapter 是否传递该信号。工具不自行重试、没有降级直线、不再调用 Vika、也不写盘。接原会话时由原生 Router 检查 output task ID 和仍有效的 revision，再交付 DTO 或引用；本地工具不发送或落地这些产物。

### 不相连的真实路段
异步请求传入 `X-Travel-Route-Evidence: amap-v5-parts` 才会用 `geometryParts: [[[lon,lat],...],...]` 表示分段道路；各部分各自绘制，不跨断点连线。连续路线仍回 `geometry`，旧协议 `amap-v5` 从不返回 `geometryParts`。同一回执重试不得切换协议；体积限制不变。
