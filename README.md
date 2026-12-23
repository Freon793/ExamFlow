# ExamFlow

Java 高级编程课程设计第 54 题，在线考试与题库系统（C/S 版）。

已完成账号通信、建考、答题和收卷判分四个阶段。师生客户端与服务端管理入口均为 Java SE 控制台，数据库读写使用原生 JDBC。管理员在本机建班、建课并录入师生。教师维护题库、随机组卷、核对名单并发布考试。学生凭一次性激活码注册后，可进入考试、提交答卷并查询回执。教师复核并发布成绩后，学生可查看本人原卷和错题。

## 构建

在仓库根目录打开 PowerShell，使用 JDK 17 或更高版本。首次构建需联网下载 Maven 和依赖。IDEA 可直接打开根目录的 `pom.xml`，将两个启动类的工作目录设为仓库根目录。

```powershell
.\mvnw.cmd clean verify
```

两个可运行 JAR 均包含 `exam-common`。客户端只需 Java 和客户端配置。MySQL 驱动和账号凭据处理仅在服务端。

## 初始化独立数据库

在 MySQL 8.0.16 或更高版本的本地开发实例中，以有建库建表权限的用户执行以下命令。先在仓库根目录进入 MySQL 客户端，确保相对路径可用。

```sql
CREATE DATABASE IF NOT EXISTS examflow CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
USE examflow;
SOURCE exam-server/src/main/resources/schema.sql
SHOW TABLES;
```

第一阶段已有数据库也可执行上述脚本，原账号和班级数据会保留。执行后应有 11 张表，包括新增的 `course`、`knowledge`、`question`、`exam`、`paper`、`paper_item`、`exam_member`、`attempt` 和 `attempt_item`。为应用准备专用数据库账号，授予该库的 SELECT、INSERT、UPDATE 权限。复制配置后填写数据库地址、用户名和密码。配置按 UTF-8 读取，Properties 文件中的反斜线需要转义。

```powershell
Copy-Item config/server.example.properties config/server.local.properties
```

只在首次配置时复制。服务端默认绑定本机 `127.0.0.1:19054`。当前 TCP 协议未加密，演示请使用虚构数据和专用密码。真实终端支持隐藏口令，IDEA 等无系统控制台的环境可能回显输入。请勿提交本地配置、账号名单和运行数据。

## 演示顺序

1. 启动服务端。依次选 4 建班、5 建课、2 创建教师、3 录入学生。学号按字符串保存，可保留前导零。核对后选 1 确认，单独记下仅显示一次的激活码。
2. 再开两个终端，各启动一个客户端。教师选 1 登录，学生先选 2 激活再选 1 登录。密码长度为 8 至 128 个字符。
3. 教师选 1 进入题库，在同一课程下各录入一道单选、多选、判断。选择题填写四个选项。单选答案可填 B，多选可填 ABC，判断填 1 或 0。特殊题可关闭选项乱序。教师选 4 查班级，两种角色均可选 9 查本人信息。
4. 教师选 2 组卷。填写课程，题源默认混合，章节和知识点留空表示不限。其余项直接回车可生成 2、4、4 分的三题小卷。核对题干、标准答案与分值，选 1 保存草稿。此时学生看不到该场考试。
5. 教师选 3，再选 1，输入草稿编号。默认 10 分钟后开考，可提前 15 分钟候考。选取班级，按需增减学号，核对去重后的名单和待激活人数，选 1 确认发布。开考前可填写原因取消考试。
6. 学生选 1 查看本人考试，输入编号进入候考室，选 1 刷新剩余时间或选 2 请求入场。开考前服务端拒绝取题，未在名单中的学生不能候考。时间按服务端时钟判断，数据库按 UTC 保存，控制台按本地时区显示。
7. 学生选择 3 可等待自动开考。已开考时直接选 2。单选输入一个字母，多选连续输入不同的字母，判断输入 1 或 0。P、N 翻页，G 跳转，M 标记，R 清空，T 查看答题卡，Q 暂离。暂离不停止计时，最后一题答完不自动交卷。
8. 教师主页选择 5，输入本人已发布的考试编号。选择 1 手动刷新，或选择 2 每两秒刷新一次，连续五次。监考只展示人数、在线状态和最近确认的进度。
9. 学生输入 S，检查已答、未答和待同步数，再选 1 确认。若尚未到最早交卷时间，可继续作答。到点时服务端按已入库答案收卷。终端阻塞在输入时按回车返回。未收到确认时，重新登录后选 2 查回执。
10. 全场截止并完成收卷后，教师选 6 查看成绩、缺考、白卷及离线异常。选 1 或 2 输入学号复核原卷或错题，核对后选 3 并确认全场发布。学生主页选 2，输入场次编号查回执，再选 1 看原卷或选 2 看错题。
11. 客户端选 0 退出登录，再选 0 并确认退出程序。服务端选 0 后选 1 安全关闭。

```powershell
java -jar exam-server/target/exam-server.jar
```

```powershell
java -jar exam-client/target/exam-client.jar
```

两个入口都允许把配置路径作为第一个参数。客户端默认读取 `config/client.properties`，可复制为 `config/client.local.properties` 后传入。

## 代码导读

| 位置 | 适合跟踪的行为 |
| --- | --- |
| [公共协议](exam-common/src/main/java/examflow/common) | Message 区分请求、响应和通知。ObjectChannel 在同一 TCP 连接上按长度分帧，每帧使用独立对象流，先限长再过滤类型、深度和数组长度。 |
| [客户端](exam-client/src/main/java/examflow/client) | ClientView 处理菜单。ExamClient 的接收线程按请求编号唤醒等待者，定时线程每 8 秒发心跳。 |
| [服务端网络](exam-server/src/main/java/examflow/server/net) | ExamServer 分开处理连接读取和业务任务。Dispatcher 按当前会话鉴权，旧连接清理时同时匹配账号与连接。 |
| [账号服务](exam-server/src/main/java/examflow/server/service/AccountService.java) | 每个事务独占 JDBC Connection。验证姓名和激活码后，用条件更新写密码摘要并清空激活凭据，影响一行才算成功。 |
| [持久化](exam-server/src/main/java/examflow/server/dao/Jdbc.java) | DAO 使用 PreparedStatement 执行参数化 SQL，唯一键约束登录号，外键约束班级。密码和激活码均用随机盐与 PBKDF2 生成摘要。 |

## 第二阶段实现要点

- [题库服务](exam-server/src/main/java/examflow/server/service/BankService.java)按会话识别作者，只有贡献教师可修改、启停或逻辑删除试题。更新时校验版本，修改过的旧页面不能覆盖新内容。
- [随机组卷](exam-server/src/main/java/examflow/server/service/RandomPaperGenerator.java)先按课程、题源和可选章节筛题，再按题型检查容量。必考点按名称匹配主知识点，重名时可限定章节。若两个知识点争用同一题位，尝试把已分配的知识点调到其他可用题位。其余位置从打乱后的题池无放回抽取。
- [建考服务](exam-server/src/main/java/examflow/server/service/ExamService.java)把预览保留在教师会话中。确认后按来源题版本复制为草稿。发布时锁定场次，重新校验题目、时间和名单，再用一个事务写入名单快照、冻结试卷并更新状态。预览和确认之间不持有数据库连接。
- [候考消息](exam-common/src/main/java/examflow/common/ExamData.java)只包含场次和本人身份。候考室从提前候考时刻开放，首次入场截止时刻起拒绝新入场。仅候考时不生成答卷，首次正式入场才创建。

题库检索与试卷预览按每页 10 题显示，名单按每页 100 人显示，场次列表显示最近创建的 100 场。组卷每种题型最多 200 题，考试时长上限 1440 分钟。这些是当前实现的输入或显示限制。

## 测试与阶段记录

普通构建运行 16 项测试，跳过 13 项需 MySQL 的集成测试。完整验证时另建空库 `examflow_test`，测试账号应能在该库建表、建立外键及增删改查。将配置复制到 `config/test.local.properties`，把 JDBC URL 的库名改为 `examflow_test` 并填好测试账号。测试会检查当前库名、执行建表脚本、生成临时档案并清理本次数据。

```powershell
$config = (Resolve-Path config/test.local.properties).Path
.\mvnw.cmd clean verify "-Dexamflow.testConfig=$config"
```

第一阶段在 Windows、JDK 25.0.2、Java 17 编译目标、Maven 3.9.12、MySQL 8.0.46 下验证。完整构建 9 项通过，涵盖对象过滤、请求关联、断线唤醒、口令摘要、并发激活、旧码失效、错误恢复、禁用账号、会话替换及教师权限。

另用一个服务端和两个客户端 JAR 在本机联调，核对双端登录、空闲 34 秒后查询、一端退出、服务端重启后重新登录。读取线程上限 32，业务线程 4，服务端读取超时 30 秒，单帧上限 64 KiB。以上为配置值，尚未做机房跨机测试或并发容量测试。

第二阶段在同一环境下完整验证 20 项通过。测试入口为 [随机组卷与边界测试](exam-server/src/test/java/examflow/server/service/RandomPaperGeneratorTest.java)和[真实 MySQL 建考测试](exam-server/src/test/java/examflow/server/ExamIntegrationTest.java)。

| 检查项 | 本阶段实测结果 |
| --- | --- |
| T01、T02 权限和题库 | 学生不能组卷或读题库，名单外学生不能入场。其他教师不可修改公共题或查看私有题。停用、删除和过期版本检查通过。 |
| T03、T04 基础组卷 | 每类各抽 1 题，总分 10，题目不重复。两道单选抽三道时提示缺 1 道，必考与排除冲突时拒绝组卷。多候选评分与偏差报告留在第五阶段。 |
| 草稿与发布 | 保存到最后一道时发现来源题变更，整份草稿回滚。名单状态变更需重新确认。并发发布仅成功一次，后续修改原题和班级不影响已发布内容。 |
| T05、T06 的前置条件 | 两个客户端 JAR 联调验证了草稿隔离、名单去重、发布、候考、提前取题拒绝及重启后查询。个人乱序、自动开考、续考及最早交卷限制仍待后续阶段。 |

## 第三阶段实现与验证

- [数据库连接](exam-server/src/main/java/examflow/server/dao/Database.java)由 DriverManager 创建。[JDBC 语句](exam-server/src/main/java/examflow/server/dao/Jdbc.java)统一绑定参数并关闭结果集和语句。[事务](exam-server/src/main/java/examflow/server/service/Transactions.java)显式关闭自动提交，成功提交，异常回滚。运行时仅额外使用 MySQL JDBC 驱动。
- [答卷服务](exam-server/src/main/java/examflow/server/service/AttemptService.java)先锁定名单行，首次入场按题型随机排列题目并保存选项映射，判断题及禁止乱序的选项保留原序。续考沿用原排列和截止时间，每次恢复递增会话版本。服务端拒绝过期会话、越权访问和到点后的写入。
- [本地暂存](exam-client/src/main/java/examflow/client/dao/AnswerStore.java)按用户、场次和答卷隔离文件。写入临时文件后再替换，保存显示答案和版本。客户端默认在工作目录下创建 `.examflow`。同一设备续考要保留该目录，模拟不同设备时可在 java 命令的 -jar 前分别指定 `-Dexamflow.home=.examflow/pc1` 和 `-Dexamflow.home=.examflow/pc2`。
- [答题控制台](exam-client/src/main/java/examflow/client/view/AnswerView.java)在每次编辑后尝试增量上传，连接可用时每两秒重试。断线后仍可在截止前作答。网络恢复后按 Q 暂离、选 1 重新连接，再登录原账号进入同一场考试，自动补传版本更新的答案。当前题号和标记只保存在内存中。

完整构建 23 项通过，含 9 项真实 MySQL 集成测试。两名学生并发在线时验证了独立答卷、换机拒绝、一人离线时另一人继续保存、超过首次入场时限后原机恢复、同版冲突、旧确认迟到及清空答案。另用教师和学生两个客户端 JAR 实测服务端停止后离线作答，重启后重新登录并补传，监考进度从 1/3 变为 2/3，清空一道后回到 1/3。联调通过调整独立演示库内新建测试场次的开考时间缩短等待。

**第三阶段结束时**　客户端在截止时停止作答。收卷与成绩功能见第四阶段。设备标识保存在本机文件中，适用于课程演示，不能证明硬件身份。当前仍为本机联调结果。

## 第四阶段实现与验证

本阶段沿用原生 JDBC 和控制台，第三阶段已有的 11 张表无需迁移。请同时更新服务端和客户端 JAR。

- [收卷服务](exam-server/src/main/java/examflow/server/service/SubmissionService.java)在启动时补收过期答卷，随后每轮扫描结束 1 秒后再查。主动交卷和自动收卷均先锁名单行，再锁答卷，按服务端时间检查截止条件。逐题得分、总分与提交状态在同一事务内提交。回执号复用答卷主键，重复提交返回已有回执。自动收卷的提交时间记为统一截止时间。
- [评分模型](exam-server/src/main/java/examflow/server/service/ScoringQuestion.java)将试卷快照中的标准答案转换为个人选项顺序。单选、判断按完全匹配给分。多选忽略顺序，全对得满分，非空真子集得半分，空答或含错项得零分。用 BigDecimal 保存半分。
- [成绩服务](exam-server/src/main/java/examflow/server/service/ResultService.java)检查场次归属、截止时间和待收答卷。教师确认后把场次从 PUBLISHED 切换为 RELEASED。学生只能查自己的已发布成绩。查卷按个人题序，分题统计按原卷题号，错题包含部分得分及空答。

| 验收项 | 验证结果 |
|---|---|
| T06、T09 | 过早交卷被拒。离线到点按已同步内容自动收卷，重连可查回执。 |
| T10、T14 | 两个提交请求与到期扫描并发，三者返回一致的回执，分项之和等于总分。模拟最后一题写入冲突，前两项回滚，重试成功。重启自动补收白卷。 |
| T11 | 4 分多选题答案为 ABC，作答 CBA、AB、A、ABD、空，依次得到 4、2、2、0、0 分。3 分题漏选得 1.5 分。 |
| T12 | 发布前学生无法查分。发布后核对个人选项与解析，拒绝跨学生查卷和跨教师发布。 |
| T13 | 应考 3 人，实考 2 人分别得 8、4 分，缺考 1 人，均分 6，第 2 题均分 3。白卷计零分，缺考不进均值，零人实考显示暂无数据。 |

完整构建通过 29 项测试，含 13 项 MySQL 集成测试。另使用本机服务端及师生客户端 JAR 验证主动交卷、取消确认、复核发布、查错题和离线自动收卷。演示仅调整独立演示库中新建场次的开考时间以缩短等待。

离线异常按服务端执行收卷时的登录连接状态判定，突发断网到连接超时之间可能有延迟。截止后未同步的本地答案不参与评分，查看回执后清理该答卷的本地暂存。本阶段不提供异常补传、人工改分、排名或 CSV 导出。
