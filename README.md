# ExamFlow

Java 高级编程课程设计第 54 题，在线考试与题库系统（C/S 版）。

已完成账号通信与建考两个阶段。管理员在本机建班、建课并录入师生。教师维护题库、随机组卷、核对名单并发布考试。学生凭一次性激活码注册后，可查看本人考试并进入候考室。

## 构建

在仓库根目录打开 PowerShell，使用 JDK 17 或更高版本。首次构建需联网下载 Maven 和依赖。IDEA 可直接打开根目录的 `pom.xml`，将两个启动类的工作目录设为仓库根目录。

```powershell
.\mvnw.cmd clean verify
```

两个可运行 JAR 均包含 `exam-common`。客户端只需 Java 和客户端配置。MyBatis、MySQL 驱动和账号凭据处理仅在服务端。

## 初始化独立数据库

在 MySQL 8.0.16 或更高版本的本地开发实例中，以有建库建表权限的用户执行以下命令。先在仓库根目录进入 MySQL 客户端，确保相对路径可用。

```sql
CREATE DATABASE IF NOT EXISTS examflow CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
USE examflow;
SOURCE exam-server/src/main/resources/schema.sql
SHOW TABLES;
```

第一阶段已有数据库也可执行上述脚本，原账号和班级数据会保留。执行后应有 9 张表，包括新增的 `course`、`knowledge`、`question`、`exam`、`paper`、`paper_item` 和 `exam_member`。为应用准备专用数据库账号，授予该库的 SELECT、INSERT、UPDATE 权限。复制配置后填写数据库地址、用户名和密码。配置按 UTF-8 读取，Properties 文件中的反斜线需要转义。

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
7. 客户端选 0 退出登录，再选 0 并确认退出程序。服务端选 0 后选 1 安全关闭。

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
| [账号服务](exam-server/src/main/java/examflow/server/service/AccountService.java) | 每个事务独占 SqlSession。验证姓名和激活码后，用条件更新写密码摘要并清空激活凭据，影响一行才算成功。 |
| [持久化](exam-server/src/main/resources/examflow/server/dao/AccountMapper.xml) | MyBatis 通过 JDBC 执行参数化 SQL，唯一键约束登录号，外键约束班级。密码和激活码均用随机盐与 PBKDF2 生成摘要。 |

## 第二阶段实现要点

- [题库服务](exam-server/src/main/java/examflow/server/service/BankService.java)按会话识别作者，只有贡献教师可修改、启停或逻辑删除试题。更新时校验版本，修改过的旧页面不能覆盖新内容。
- [随机组卷](exam-server/src/main/java/examflow/server/service/RandomPaperGenerator.java)先按课程、题源和可选章节筛题，再按题型检查容量。必考点按名称匹配主知识点，重名时可限定章节。若两个知识点争用同一题位，尝试把已分配的知识点调到其他可用题位。其余位置从打乱后的题池无放回抽取。
- [建考服务](exam-server/src/main/java/examflow/server/service/ExamService.java)把预览保留在教师会话中。确认后按来源题版本复制为草稿。发布时锁定场次，重新校验题目、时间和名单，再用一个事务写入名单快照、冻结试卷并更新状态。预览和确认之间不持有数据库连接。
- [候考消息](exam-common/src/main/java/examflow/common/ExamData.java)只包含场次和本人身份。候考室从提前候考时刻开放，首次入场截止时刻起拒绝新入场。候考信息按需刷新，尚未生成个人答卷。

题库检索与试卷预览按每页 10 题显示，名单按每页 100 人显示，场次列表显示最近创建的 100 场。组卷每种题型最多 200 题，考试时长上限 1440 分钟。这些是当前实现的输入或显示限制。

## 测试与阶段记录

普通构建运行 12 项测试，跳过 8 项需 MySQL 的集成测试。完整验证时另建空库 `examflow_test`，测试账号应能在该库建表、建立外键及增删改查。将配置复制到 `config/test.local.properties`，把 JDBC URL 的库名改为 `examflow_test` 并填好测试账号。测试会检查当前库名、执行建表脚本、生成临时档案并清理本次数据。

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

**阶段边界**　当前演示止于候考。到达开考时间后仍不下发试题。第三阶段实现个人答卷、计时、同步与恢复，第四阶段处理收卷、判分和成绩发布。
