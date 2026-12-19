# 入库加载与同步请求优化

货柜入库工作台使用新的离线采集、异常凭证和补传流程，见[按货柜连续扫码](FSCMInboundCollection.md)。本文中的库位批次与在线补查适用于原流程。

## 入库列表与作业明细

- 入库列表先读当前账号和工作空间的本地订单。Room 按单据批量汇总箱快照和本地操作，柜级事件单独去重。显式离线时只读取一次。在线时进行中、已完成各请求一次，后台准备基础资料直接排入 WorkManager。
- 入库作业明细优先显示本地完整快照。需要刷新时，第一页读取总数和统计，其余页最多并发两页，按页号合并并校验数量、唯一箱计划和工作空间。整单校验成功后才替换快照，下载失败继续使用旧数据。
- 明细页下拉刷新完成表示本单箱明细已保存。箱码映射、同仓跨单目录由按账号、工作空间和单据区分的后台任务更新，可退出明细页。产品图片资料独立刷新。离线作业仍需检查相应柜的本地目录和库位资料。
- 工作台进入显式离线模式时只解码一次已下载的柜目录。扫码、异常确认和传输仍使用原有本地事务与独立队列。

### 实机计时

通过 `adb logcat -s FscmInboundSync:I` 查看耗时。列表的 `list remote=false` 表示本地汇总，`remote=true` 包含联网更新。工作台的 `catalog cached` 和 `catalog remote` 分别记录本地目录解码和远端目录准备。作业明细的 `snapshot` 包含分页、落库和本地记录核对，`detail` 包含此次快照及单据头、状态重算和任务排队。两项有重叠，不能相加。`references` 单列后台资料耗时。

复测时保留完整缓存，对同一设备、同一单据分别记录缓存打开、下拉刷新和后台准备。页面耗时从现场操作起算，同时核对列表、工作台、明细数量和图片。禁止在生产单上提交测试扫码。离线连续扫码使用独立测试数据库，步骤见[按货柜连续扫码](FSCMInboundCollection.md)。

## 原库位批次与同步

入库及采集页优先读本地完整单据快照，过期时共用单据刷新任务；首次无缓存按分页准备。下拉/手动同步只上传当前单据（含当前入口确认的跨单入库事件），随后刷新当前单据箱资料及必要识别资料。同时异步强制刷新中心库位、SKU 及箱码资料，不遍历其他单据。

入库详情的“更新离线资料”同时更新本单箱明细、库位、SKU、箱码及同仓跨单目录，分别展示本单箱明细与基础资料的结果。本单快照下载按用户、工作空间和单据合并。库位与 SKU 有效期及后台检查周期改为两小时；库位/SKU 两类下载并发，其他阶段顺序执行。登录、前台恢复、网络恢复及进入入库会话异步检查资料。在线扫描的缺失/过期库位和 SKU 通过中心定向查询补齐，有效缓存及显式离线仍使用本地资料，具体规则见 `FSCMOfflineReferenceData.md`。其他业务控制器保留原默认行为。

草稿库位和箱码采集不调度整单同步；存在可上传记录才排队。手动任务按用户/工作空间/单据合并；快照下载独立按同一范围合并。上传确认之后必须使用在确认之后启动的快照，正在下载的旧请求结束后最多追加一次。下载失败不缓存成功结果；重试重新尝试下载。上传沿用既有串行互斥及幂等机制。

工作区读取不再写入重算状态；箱码映射、SKU 批量读取，复用快照，统计在后台计算。缺失/过期 SKU 的中心查询按最多 400 条合并，单次读取最多等待五秒。采集页商品统计与箱明细共用一次本地读取和计算；标题只读本地单据头，采集数量由本地箱投影提供，不再额外构建工作区。产品图片所需的商品汇总在后台按需下载。混箱、异常、草稿、待上传和冲突统计口径不变。

前台显示上传、下载和识别资料阶段，箱快照显示已下载/总数。基础资料后台更新独立显示，不占用下拉动画。已存在的数据在网络刷新期间保持可见，扫码不依赖刷新完成。

本单扫码先按短码、箱号或 UID 匹配本单明细，再核对映射与同仓归属。仅在在线缺少本单记录时补取一次明细并重试。Room 22→23 将旧仓库 JSON 拆为按箱计划索引的行，整仓下载完整后事务替换；单品箱的短码采集可从本单快照读取 SKU 和每箱数量。

## 接口兼容

`GET receiving-sessions/:id/inbound-items` 新增可选 `include_total=false`。默认仍返回 total；省略总数时返回 has_more，以多取一条判断后续页。App 首请求取总数和统计，后续页跳过。旧服务端忽略新增参数时 App 仍可分页。

非统计、非收货状态筛选请求，只计算当前页箱的收货状态、手动收货、采购事实/锁定和作废恢复状态。状态筛选及整单统计仍使用整单状态，避免改变筛选结果。采购来源快照仍需解析整单 JSON；未引入版本增量协议或跨请求一致性快照。

完整分页和数量/重复验证成功后才替换 Room 快照。SKU 按原始大小写保存，只拒绝重复 ID 或精确编码；先精确匹配，再仅允许唯一的大小写候选。分页异常、账号变化不替换完整缓存；本地待上传、冲突仍保留。服务端最终校验不变。Room 20→21 重建旧 SKU 缓存并增加大写候选索引，中心数据库无迁移，详见 `FSCMOfflineReferenceData.md`。

## 代码位置

- data/LocalInbound.kt、LocalInboundSync.kt、InboundRefreshCoordinator.kt：当前单据同步、任务合并、下载校验、分阶段进度。
- data/BoxLabelMappingCache.kt、LocalSkuCatalog.kt：批量本地识别资料读取。
- data/CrossOrderReceiving.kt、ui/CrossOrderReceivingPanel.kt：当前入库来源范围同步及目录互斥；入库页进入时不自动联网。
- data/ReceivingProductProgress.kt、ui/ReceivingProductProgressScreens.kt：缓存优先采集页及后台计算。
- ui/InboundManagementViewModels.kt、InboundManagementScreens.kt、四套 strings_inbound.xml：独立资料入口和同步反馈。
- 后端 receiving_session_handler.go、receiving_local_receipt_service.go、receiving_purchase_management.go、receiving_local_scan_service.go 及相关 DAO：分页可选总数与限定箱状态查询。

## 验证与设备验收

本地日志 `FscmInboundSync` 输出单据快照行数、页数和耗时，不输出扫描码。目标设备须分别测试500、5000、20000箱，记录首屏和扫码 P50/P95、请求数量、字节数及同步阶段耗时。库位识别目标 P95 ≤ 200ms，缓存首屏目标 P95 ≤ 500ms；本机测试不代替目标手持设备验收。

### 历史本地验证记录（两小时资料调整前）

- `.\gradlew.bat :app:testDemoDebugUnitTest :app:assembleDemoDebug :app:spotlessKotlinCheck --no-build-cache --continue`：307项单元测试通过，零失败/跳过，demoDebug APK生成。
- 格式检查仅剩原有5个文件：FscmModels.kt、BoxLabelManagementScreen.kt、FscmApp.kt、InboundChangeLocationRoomTest.kt、InboundPreviewAssignmentTest.kt。本次修改文件通过格式检查；没有批量整理无关文件。
- 本机 JDK25 与现有 JaCoCo 对 JDK内部类的插桩产生 major69 兼容警告；单元测试断言通过，不据此声称完整覆盖率。
- 后端执行分页/工作空间隔离、手动收货、采购保护、并发作废和分页状态等测试，含 PostgreSQL 隔离 schema 测试，全部通过。500/5000/20000箱规模结果见后端功能文档。
- 未连接目标手持设备；首屏/扫码 P50/P95、实际弱网请求字节数尚未验收。未创建提交，未部署生产。
