# 高德路线交接

已保存的地图行程打开后，每一站的「路线」允许选择驾车、公交、步行或骑行。仅在用户选择出行方式后把这一个站点的 GCJ-02 坐标和地点名交给高德；不传行程全文、账号、设备位置或预计时间，不用应用内地图 Key。起点和实际路线由高德处理，行程页不自行计算或更新时间。

1. 优先通过 Android `ACTION_VIEW` 打开高德地图包 `com.autonavi.minimap`（`amapuri://route/plan/`、`dlat/dlon`、`dev=0`、`t=0/1/2/3`）。[高德 Android 路径规划文档](https://lbs.amap.com/api/amap-mobile/guide/android/route)
2. 无可启动的高德 App 时，给出提示；仅在用户选择「打开网页版」后，打开高德 HTTPS 网页规划（`to=经度,纬度[,地点名]`、`mode=car/bus/walk/ride`、`callnative=0`）。地名含英文逗号时，网页仅传坐标，避免被当成字段分隔符。没有应用能打开网页则显示安装/浏览器提示。[高德网页路径规划文档](https://lbs.amap.com/api/uri-api/guide/travel/route)
3. 直接尝试 Android Intent 并处理不可用，不读取手机已安装的应用列表。[Android 包可见性文档](https://developer.android.com/training/package-visibility/use-cases)

本地验证（JDK 17 或以上）：

```sh
out="$(mktemp -d)"
javac --release 17 -encoding UTF-8 -d "$out" \
  app/src/main/java/com/example/travelguide/itinerary/AmapRouteHandoff.java \
  tests/AmapRouteHandoffHostTest.java
java -cp "$out" com.example.travelguide.itinerary.AmapRouteHandoffHostTest
rm -r "$out"
```

真机检查：在带高德 App 的手机上，从已保存行程选任一点，核对 4 种模式及终点；在未安装高德、但有浏览器的手机上确认不会直接跳网页，手动选择后核对高德网页；返回 App 后确认本地路线未变。原生骑行需要高德 App V7.8.8 及以上，网页版骑行仅移动端支持。Android 成功启动只证明交接已发出，不证明第三方已算出路线。
