# 部署后验收表（未执行的项目请勿标通过）

## 已执行的本地检查
- Wrangler本地D1迁移、Worker静态资源、DO WebSocket、R2模拟器。
- 两个独立Chromium上下文：昵称进入大厅，实时文字、刷新持久化、幂等重试、作者删除/他人删除拒绝。
- 私房未授权history/state/download/call/WS拒绝，错误口令拒绝，正确加入，刷新保持短授权。
- 图片上传UI实际发送与另一浏览器解码；浏览器实际编码WebM视频后通过上传UI发送，另一浏览器读取视频尺寸；语音录制后通过R2流程发送并由另一浏览器实际播放。
- 未上传确认409，实际5字节文件PUT/确认/下载/他人票据拒绝/删除后404；range与suffix-range。
- Chromium合成麦克风MediaRecorder真实编码、blob音频元数据解码、360px无横向溢出；不是物理麦克风验收。
- MIME大小限制、取消后不能确认、错误Content-Length拒绝、输入HTML按纯文本显示、恶意Origin拒绝。
- 50条游标分页不重叠；私人授权过期后HTTP与WS心跳拒绝。
- 没配置SFU返回503，无假连通。
- 另2项SFU合同测试只用本地桩服务检查实际路径/方法、目标权限、待协商与清理状态、未知写结果不重放，不是连通性测试。

## 待账号/部署/真机完成
1. 远程全新数据库迁移、DO创建、R2私有、实际域名TLS；重启/DO hibernate后双端补历史。
2. 真实R2 S3 CORS直传：PNG/JPEG/视频/录音/普通文件，120秒过期、重复PUT不能覆盖已发送media对象；100MB视频弱网/取消；Cron和staging生命周期确认物理删除。
3. 两个独立浏览器：一对一语音和视频双方听见/看见，接听/拒绝/忙线/30秒超时，静音、关镜头、挂断。
4. 三台设备多人：所有发布/订阅真实有效；新加入/离开远端画面轨道正常；8人限制，拒绝第9人。
5. Android Chrome和iOS Safari真麦克风录制试听/发送、接收播放、摄像头切换、软键盘、播放自动权限。
6. TURN网络：UDP禁用/严格NAT、网络切换、断网恢复与失败提示；未配置TURN不保证可连。
7. 私房授权到期/旧Cookie/旧票据/复制链接到另一浏览器/伪造轨道目标，均不能读媒体或获得SFU订阅。
8. 拒绝摄像头/麦克风仍可文字聊天；关闭页面设备灯灭；45秒租约和alarm能关闭已知SFU轨道。
9. 长历史游标滚动、断线漏消息补齐、并发重试、跨服务失败后重试、删除期间下载及垃圾清理。

目前无Cloudflare账号部署凭证、SFU App Secret、R2 S3 token和多台真实设备，以上不得用本地模拟结果替代。

## 消息搜索与输入中提示（2026-12-04 新增）
- 已做：`tests/search.test.mjs` 覆盖 LIKE 通配符转义、片段截断与代理对安全；`pnpm typecheck`、`node --check public/app.js`、`wrangler deploy --dry-run` 通过。
- 已做（本机 Chromium + stub API/WebSocket，不连真实 Worker）：输入中提示显示与对端消息到达后清除、客户端实际发送 typing 控制帧、搜索面板打开/关键词高亮/点击结果跳转高亮/空结果状态，390px 与 360px 无横向溢出。
- 待跑（需要可用的本地 workerd）：`tests/integration.test.mjs` 中「room search …」「typing indicator …」两项；覆盖搜索命中/通配符不放大、空关键词 400、私房未授权 403、删除后不再命中，以及输入提示广播与消息到达后清除。
- 待真机目测：iOS Safari / Android 真机上搜索面板观感、软键盘弹起后的布局，以及多人同时输入时的提示文案与自动消失时机。

## 实时链路显示（2026-12-04 新增）
- 已做：`tests/live-path.test.mjs` 覆盖 transport 选中对、nominated 回退、单一 succeeded 对、relay/srflx/host 判定与统计缺失时不误报；`node --check public/live-path.js` 通过。
- 待真机/双端：真实屏幕共享或大文件传输后确认面板显示与实际网络一致（同一 Wi-Fi 显示「同一局域网」、TURN 开启时显示「服务器中继」）。

## 直连/中继连接健壮性（2026-12-04）
- 已做（代码审查 + 语法检查）：中继模式缺 relay 候选时给出明确错误；候选类型与模式不符直接拒绝；ICE 收集超时 7s→15s；失败状态附带 ICE 错误码；连接后 1.5s 再取一次统计，避免首次 `getStats()` 尚无选中对。
- 未做/未验：真实公网 TURN（Cloudflare Realtime TURN 或公网 coturn）、跨网络两端、两台同 Wi-Fi 实体设备；仓库现有的中继验收只在同一主机的隔离网络命名空间 + 本地 coturn 下运行。
