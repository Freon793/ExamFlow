# ExamFlow

Java 高级编程课程设计第 54 题，在线考试与题库系统。

管理员在服务端建班、建课和录入师生。教师通过控制台维护题库、组卷、发布考试、监考和复核。学生激活账号后参加考试，支持原机续考，成绩公布后可查原卷、错题和解析。

## 选择运行方式

在 Windows 的 PowerShell 中打开项目根目录。准备 JDK 17 或更高版本和 MySQL 8.0.16 或更高版本。首次构建需联网下载 Maven 和依赖。以下三种用途使用独立数据库。

| 用途 | 数据库 | 操作入口 |
| --- | --- | --- |
| 课堂演示 | `examflow_demo` | 直接按[演示指南](demo/README.md)启动，含两班六名虚构学生、24 道题和一份草稿 |
| 从空库开始 | `examflow` | 依次执行下方构建、初始化和启动步骤，再由管理员建档 |
| 完整回归 | `examflow_test` | 按[测试说明](#测试与验收)运行，测试工具会创建并清理测试数据 |

## 构建

```powershell
.\mvnw.cmd clean verify
```

构建生成 `exam-server/target/exam-server.jar` 和 `exam-client/target/exam-client.jar`。两个 JAR 都包含公共协议模块，只有服务端需要 MySQL 驱动。IDEA 可打开根目录的 `pom.xml`，将两个启动类的工作目录设为项目根目录。

## 初始化空库

在项目根目录启动 MySQL 命令行客户端，使用有建库建表权限的账号执行以下命令。

```sql
CREATE DATABASE examflow CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
USE examflow;
SOURCE exam-server/src/main/resources/schema.sql
SHOW TABLES;
```

执行一次 [schema.sql](exam-server/src/main/resources/schema.sql) 即可创建全部 12 张表，包括场次变更记录表 `exam_event`。`SHOW TABLES` 应返回 12 行。脚本会跳过同名表，保留已有记录，不会修改已有表的结构。已初始化的库直接启动即可。

为应用账号授予该库的 `SELECT`、`INSERT`、`UPDATE` 权限。首次配置时回到 PowerShell 复制模板，已有本地配置时跳过此命令。

```powershell
Copy-Item config/server.example.properties config/server.local.properties
```

在 `config/server.local.properties` 中填写 `db.url`、`db.user` 和 `db.password`。按 UTF-8 保存，字面反斜线写作 `\\`。本地配置、账号文件与个人答卷均不随源码分发。

## 启动与连接

先在一个终端启动服务端，出现“ExamFlow 已启动”后，在其他终端分别启动教师和学生客户端。

```powershell
java -jar exam-server/target/exam-server.jar
```

```powershell
java -jar exam-client/target/exam-client.jar
```

默认服务地址为 `127.0.0.1:19054`。服务端读取 `config/server.local.properties`，客户端读取 `config/client.properties`。两端均可通过第一个命令行参数指定配置文件。跨电脑运行时，将服务端 `host` 设为本机内网地址，将客户端的默认配置复制为 `config/client.local.properties`，在副本中填入同一地址和端口，再执行以下命令。

```powershell
java -jar exam-client/target/exam-client.jar config/client.local.properties
```

客户端只连接服务端。TCP 通信未加密，请仅在可信网络内用虚构数据演示。IDE 控制台可能回显口令。

## 从建档到归档

1. 启动服务端。依次选 4 建班、5 建课、2 创建教师、3 录入学生。学号按字符串保存，可保留前导零。核对后选 1 确认，单独记下仅显示一次的激活码。
2. 再开两个终端，各启动一个客户端。教师选 1 登录，学生先选 2 激活再选 1 登录。密码长度为 8 至 128 个字符。
3. 教师选 1 进入题库，在同一课程下各录入一道单选、多选、判断。选择题填写四个选项。单选答案可填 B，多选可填 ABC，判断填 1 或 0。特殊题可关闭选项乱序。教师选 4 查班级，两种角色均可选 9 查本人信息。
4. 教师选 2 组卷。填写课程，题源默认混合，章节和知识点留空表示不限。其余项直接回车可生成 2、4、4 分的三题小卷。核对题干、标准答案与分值，选 1 保存草稿。此时学生看不到该场考试。
5. 教师选 3，再选 1，输入草稿编号。默认 10 分钟后开考，可提前 15 分钟候考。选取班级，按需增减学号，核对去重后的名单和待激活人数，选 1 确认发布。开考前可填写原因取消考试。
6. 学生选 1 查看本人考试，输入编号进入候考室，选 1 刷新剩余时间或选 2 请求入场。开考前服务端拒绝取题，未在名单中的学生不能候考。时间按服务端时钟判断，数据库按 UTC 保存，控制台按本地时区显示。
7. 学生选择 3 可等待自动开考。已开考时直接选 2。单选输入一个字母，多选连续输入不同的字母，判断输入 1 或 0。P、N 翻页，G 跳转，M 标记，R 清空，T 查看答题卡，Q 暂离。暂离不停止计时，最后一题答完不自动交卷。
8. 教师主页选择 5，输入本人已发布的考试编号。选择 1 手动刷新，或选择 2 每两秒刷新一次，连续五次。监考只展示人数、在线状态和最近确认的进度。
9. 学生输入 S，检查已答、未答和待同步数，再选 1 确认。若尚未到最早交卷时间，可继续作答。到点时服务端按已入库答案收卷。终端阻塞在输入时按回车返回。未收到确认时，重新登录后选 2 查回执。
10. 全场截止并完成收卷后，教师选 6 查看成绩、缺考、白卷及离线异常。选 1 或 2 输入学号复核原卷或错题，核对后选 3 并确认全场发布。学生主页选 2，输入场次编号查回执，再选 1 看原卷、2 看错题或 4 看未答题。按题型显示小计，漏选得半分时标明“部分得分”。
11. 教师选 3 进入场次管理，选 3 确认归档。归档后仍可按原权限查卷。场次管理选 4 查看本人场次的变更记录。
12. 客户端选 0 退出登录，再选 0 并确认退出程序。服务端选 0 后选 1 安全关闭。在考或有未收答卷时，管理员菜单会拒绝关闭。

### 场次状态

草稿 → 已发布 → 候考中 → 考试中 → 已结束 → 阅卷中 → 成绩已发布 → 已归档。开考前允许取消并保留原因。候考、考试和结束由服务端按时钟和答卷状态判断，截止后尚有答卷待收时显示“收卷中”。教师首次打开完整统计时进入阅卷，复核后统一发布。创建、发布、取消、复核、成绩发布及归档在相应事务中写入变更记录，时间为 UTC。

离线异常按服务端执行收卷时的登录连接状态判定，突发断网到连接超时之间可能有延迟。截止后未同步的本地答案不参与评分，查看回执后清理该答卷的本地暂存。

### 进阶组卷

教师主页选 2。输入基础规则后，进阶规则默认关闭。启用时可按下表尝试。百分比输入 0 到 100 的整数，回车保留原值，输入 `-` 清除。各项可选，每项最多 512 个字符。

| 规则 | 输入示例 | 作用 |
|---|---|---|
| 主知识点最低题量 | `集合:2,线程:1` | 硬约束。基础必考点默认至少 1 题，与最低题量取较大值。 |
| 综合难度与允许偏差 | 分别填 `55`、`5` | 五级难度映射为 10%、30%、50%、70%、90%，按分值加权。只惩罚超出容差的部分。 |
| 难度分布 | `10,20,40,20,10` | 依次填写五档分值百分比，合计 100。 |
| 章节分值占比 | `第一章:40,第二章:60` | 合计 100。未指定章节的目标为零。跨章组卷时将基础章节限制留空。 |
| 指定知识点及覆盖率 | 分别填 `集合,线程`、`90` | 按覆盖到的指定主知识点数量计算，只惩罚不足部分。 |

[组卷算法](exam-server/src/main/java/examflow/server/service/RandomPaperGenerator.java)优先为题源稀少的知识点分配题位，必要时将已分配的需求转移到其他可用题型。按题型随机无放回补齐。题源不足、配额冲突或总分不符时保留规则供修改。

启用软目标时串行生成 5 份候选，各尝试最多 10 次同题型等分值换题。只接受满足最低题量、不重复且得分更高的替换。[评分方法](exam-server/src/main/java/examflow/server/service/PaperEvaluation.java)对两类分布分别计算各项占比绝对差之和的一半。所有启用指标等权，评分为 100 ×（1 − 平均损失）。例如难度实际 57%、目标 55%、容差 5 个百分点，覆盖率实际 80%、目标 90%，仅启用这两项时得 95 分。

预览可查看候选评分和入选卷的目标、实际值及差额。选 2 重新抽取，选 3 修改规则，选 4 再生成一轮并保留两轮中较优的一份。有限次搜索不保证全局最优。无软目标时直接抽取一份合格卷。确认保存后，规则和入选报告随试卷快照保存。

题库检索每页 10 题，试卷预览每页 5 题，首页额外显示偏差报告，名单按每页 100 人显示，场次列表显示最近创建的 100 场。组卷每种题型最多 200 题，考试时长上限 1440 分钟。这些是当前实现的输入或显示限制。

## 代码导读

| 位置 | 适合跟踪的行为 |
| --- | --- |
| [公共协议](exam-common/src/main/java/examflow/common) | Message 区分请求、响应和通知。ObjectChannel 在同一 TCP 连接上按长度分帧，每帧使用独立对象流，先限长再过滤类型、深度和数组长度。 |
| [客户端](exam-client/src/main/java/examflow/client) | ClientView 处理菜单。ExamClient 的接收线程按请求编号唤醒等待者，定时线程每 8 秒发心跳。 |
| [服务端网络](exam-server/src/main/java/examflow/server/net) | ExamServer 分开处理连接读取和业务任务。Dispatcher 按当前会话鉴权，旧连接清理时同时匹配账号与连接。 |
| [账号服务](exam-server/src/main/java/examflow/server/service/AccountService.java) | 每个事务独占 JDBC Connection。验证姓名和激活码后，用条件更新写密码摘要并清空激活凭据，影响一行才算成功。 |
| [持久化](exam-server/src/main/java/examflow/server/dao/Jdbc.java) | DAO 使用 PreparedStatement 执行参数化 SQL，唯一键约束登录号，外键约束班级。密码和激活码均用随机盐与 PBKDF2 生成摘要。 |

### 题库与场次


- [题库服务](exam-server/src/main/java/examflow/server/service/BankService.java)按会话识别作者，只有贡献教师可修改、启停或逻辑删除试题。更新时校验版本，修改过的旧页面不能覆盖新内容。
- [建考服务](exam-server/src/main/java/examflow/server/service/ExamService.java)把预览保留在教师会话中。确认后按来源题版本复制为草稿。发布时锁定场次，重新校验题目、时间和名单，再用一个事务写入名单快照、冻结试卷并更新状态。预览和确认之间不持有数据库连接。
- [候考消息](exam-common/src/main/java/examflow/common/ExamData.java)只包含场次和本人身份。候考室从提前候考时刻开放，首次入场截止时刻起拒绝新入场。仅候考时不生成答卷，首次正式入场才创建。

### 数据库与答题同步

- [数据库连接](exam-server/src/main/java/examflow/server/dao/Database.java)由 DriverManager 创建。[JDBC 语句](exam-server/src/main/java/examflow/server/dao/Jdbc.java)统一绑定参数并关闭结果集和语句。[事务](exam-server/src/main/java/examflow/server/service/Transactions.java)显式关闭自动提交，成功提交，异常回滚。运行时仅额外使用 MySQL JDBC 驱动。
- [答卷服务](exam-server/src/main/java/examflow/server/service/AttemptService.java)先锁定名单行，首次入场按题型随机排列题目并保存选项映射，判断题及禁止乱序的选项保留原序。续考沿用原排列和截止时间，每次恢复递增会话版本。服务端拒绝过期会话、越权访问和到点后的写入。
- [本地暂存](exam-client/src/main/java/examflow/client/dao/AnswerStore.java)按用户、场次和答卷隔离文件。写入临时文件后再替换，保存显示答案和版本。客户端默认在工作目录下创建 `.examflow`。同一设备续考要保留该目录，模拟不同设备时可在 java 命令的 -jar 前分别指定 `-Dexamflow.home=.examflow/pc1` 和 `-Dexamflow.home=.examflow/pc2`。
- [答题控制台](exam-client/src/main/java/examflow/client/view/AnswerView.java)在每次编辑后尝试增量上传，连接可用时每两秒重试。断线后仍可在截止前作答。网络恢复后按 Q 暂离、选 1 重新连接，再登录原账号进入同一场考试，自动补传版本更新的答案。当前题号和标记只保存在内存中。

### 交卷与成绩

- [收卷服务](exam-server/src/main/java/examflow/server/service/SubmissionService.java)在启动时补收过期答卷，随后每轮扫描结束 1 秒后再查。主动交卷和自动收卷均先锁名单行，再锁答卷，按服务端时间检查截止条件。逐题得分、总分与提交状态在同一事务内提交。回执号复用答卷主键，重复提交返回已有回执。自动收卷的提交时间记为统一截止时间。
- [评分模型](exam-server/src/main/java/examflow/server/service/ScoringQuestion.java)将试卷快照中的标准答案转换为个人选项顺序。单选、判断按完全匹配给分。多选忽略顺序，全对得满分，非空真子集得半分，空答或含错项得零分。用 BigDecimal 保存半分。
- [成绩服务](exam-server/src/main/java/examflow/server/service/ResultService.java)检查场次归属、截止时间和待收答卷。教师确认后把场次从 REVIEWING 切换为 RELEASED。学生只能查自己的已发布成绩。查卷按个人题序，分题统计按原卷题号，错题包含部分得分及空答。

## 测试与验收

普通构建执行 22 项，跳过 16 项 MySQL 集成测试。完整回归需要独立空库。使用有建库权限的账号在 MySQL 中执行以下语句。

```sql
CREATE DATABASE examflow_test CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
```

复制 `config/server.example.properties` 为 `config/test.local.properties`，将 JDBC 地址中的库名改为 `examflow_test`，填写有权在该库建表、建立外键及增删改查的测试账号。测试工具会检查库名并执行建表脚本。在项目根目录运行以下命令。

```powershell
$config = (Resolve-Path config/test.local.properties).Path
.\mvnw.cmd clean verify "-Dexamflow.testConfig=$config"
```

完整回归共 38 项，公共模块 3 项、服务端 31 项、客户端 4 项。各模块的测试报告位于对应的 `target/surefire-reports` 目录。

| 范围 | 核验结果 |
|---|---|
| T01、T02 | 注册激活、题库权限、题目校验和停用、未入名单拒绝入场。 |
| T03、T04 | 单选缺 1 题时拒绝生成。修改规则后成功出卷，控制台复现四项评分 87.50。检查配额、分布、覆盖率、继续优化与分页。 |
| T05、T06 | 两名学生按个人选项选择同一正确内容，发布后修改来源题不影响快照和得分。验证候考、迟到、提前交卷时间边界。 |
| T07、T08 | 旧版本不会覆盖新答案，断线后本地作答、重启重连补传和清空同步通过。 |
| T09、T10、T11 | 离线自动收卷、并发提交唯一回执、分项与总分一致及多选半分规则通过。 |
| T12、T13、T14 | 验证发布权限、缺考与白卷、重启补收、失败回滚。另检查归档后按原授权只读查卷、拒绝再次发布及越权读取记录。 |

本机另用打包后的服务端和客户端按真实时钟完成候考、两人同时入场、主动交卷、离线到点收卷、缺考统计、查卷及归档。同步入场连续验证 5 轮。三种题型各抽取 200 题时无重复，12 道长题分三页预览后可保存。上述结果仅覆盖本机，未进行机房跨电脑联调或班级规模压测。

可从 [并发和考试流程测试](exam-server/src/test/java/examflow/server/ExamIntegrationTest.java)、[客户端连接测试](exam-client/src/test/java/examflow/client/net/ExamClientTest.java)和[演示说明](demo/README.md)复核。
