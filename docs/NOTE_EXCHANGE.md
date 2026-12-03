# 免登录游记交换

1. 启动 App，进入「旅行笔记」并保存一篇笔记。
2. 打开该笔记，点「导出游记」。App 先准备完整文件，再打开系统文件选择器，让你选文件名和保存位置。写入失败会提示；系统选择器可能返回现有文档，App 不会自动删除外部文件。
3. 用你选择的渠道把 JSON 发给另一位同学。App 自己不会发送、上传或发布游记。
4. 对方在 App 里主动点「导入游记」并选择文件。收到的内容会标记为「收到的游记」，可阅读文字、浏览照片、按需删除或重新导出，不会混成自己的原创笔记。

用的是**两台设备之间的文件交换**，不是公共在线列表。没有登录、联网或自动导入，也不验证文件的作者身份。可以在同一台设备导入自己的导出文件来演示流程；这不等于已经验收了两台设备间的文件传输。

## 包含哪些内容

- 标题、正文、最多六张经压缩重新编码的 JPEG，以及可选地点名称。
- 地点名称只是文字。不交换本机图钉 ID、坐标、账户、附件路径或 URI；不会尝试用文字查询地图。
- 文件上限 4 MiB，单张 JPEG 上限 450 KiB、最长边 960 像素。缺失或无法编码的照片会让导出失败，不会跳过后声称全部导出。导入后照片存在 App 私有目录。
- 同一份文件再次导入会创建另一份独立副本，不会覆盖已有笔记。
- SQLite 版本 1 升级为版本 2 时保留已有笔记与照片关联，并默认标记为自己的笔记。

## 验收

```sh
python3 tests/test_notes_schema.py -v
mkdir -p /tmp/travel-notes-codec
javac -d /tmp/travel-notes-codec \
  app/src/main/java/com/example/travelguide/notes/NoteRules.java \
  app/src/main/java/com/example/travelguide/notes/NoteExchange.java \
  tests/NoteExchangeHostTest.java
java -cp /tmp/travel-notes-codec com.example.travelguide.notes.NoteExchangeHostTest
```

在两台 Android 设备上分别验收系统文件选择器、文件传输、导入的 JPEG、已收到游记只读显示、取消选择、畸形或超大文件的拒绝和 v1 版本覆盖安装升级。主机测试针对实际 JSON 编解码和实际 SQLite DDL，不替代这些设备验证。
