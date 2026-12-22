# ExamFlow

Java 高级编程课程设计第 54 题，在线考试与题库系统（C/S 版）。

当前完成第一阶段的账号与通信。管理员在服务端本机建班、创建教师、录入学生。学生凭学号、姓名和一次性激活码注册。师生共用控制台客户端，登录后可查本人信息，教师还可查班级列表。

## 构建

在仓库根目录打开 PowerShell，使用 JDK 17 或更高版本。首次构建需联网下载 Maven 和依赖。IDEA 可直接打开根目录的 `pom.xml`，将两个启动类的工作目录设为仓库根目录。

```powershell
.\mvnw.cmd clean verify
```

两个可运行 JAR 均包含 `exam-common`。客户端只需 Java 和客户端配置。MyBatis、MySQL 驱动和账号凭据处理仅在服务端。

## 初始化独立数据库

在 MySQL 8.0.16 或更高版本的本地开发实例中，以有建库建表权限的用户执行以下命令。先在仓库根目录进入 MySQL 客户端，确保相对路径可用。

```sql
CREATE DATABASE examflow CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
USE examflow;
SOURCE exam-server/src/main/resources/schema.sql
SHOW TABLES;
```

应看到 `class_group` 和 `user_account`。为应用准备专用数据库账号，授予该库的 SELECT、INSERT、UPDATE 权限。复制配置后填写数据库地址、用户名和密码。配置按 UTF-8 读取，Properties 文件中的反斜线需要转义。

```powershell
Copy-Item config/server.example.properties config/server.local.properties
```

只在首次配置时复制。服务端默认绑定本机 `127.0.0.1:19054`。当前 TCP 协议未加密，演示请使用虚构数据和专用密码。真实终端支持隐藏口令，IDEA 等无系统控制台的环境可能回显输入。请勿提交本地配置、账号名单和运行数据。

## 演示顺序

1. 启动服务端。依次选 4 建班、2 创建教师、3 录入学生。学号按字符串保存，可保留前导零。核对后选 1 确认，单独记下仅显示一次的激活码。
2. 再开两个终端，各启动一个客户端。教师选 1 登录，学生先选 2 激活再选 1 登录。密码长度为 8 至 128 个字符。
3. 服务端选 1 应显示两个已登录用户。教师选 2 查询班级，学生选 1 核对本人班级。退出一端后另一端仍可查询。用同一账号再次登录，旧端收到通知并失效。
4. 客户端选 0 退出登录，再选 0 并确认退出程序。服务端选 0 后选 1 安全关闭。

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

## 测试与阶段记录

普通构建运行 6 项测试，跳过 3 项需 MySQL 的集成测试。完整验证时另建空库 `examflow_test`，测试账号应能在该库建表、建立外键及增删改查。将配置复制到 `config/test.local.properties`，把 JDBC URL 的库名改为 `examflow_test` 并填好测试账号。测试会检查当前库名、执行建表脚本、生成临时档案并清理本次数据。

```powershell
$config = (Resolve-Path config/test.local.properties).Path
.\mvnw.cmd clean verify "-Dexamflow.testConfig=$config"
```

第一阶段在 Windows、JDK 25.0.2、Java 17 编译目标、Maven 3.9.12、MySQL 8.0.46 下验证。完整构建 9 项通过，涵盖对象过滤、请求关联、断线唤醒、口令摘要、并发激活、旧码失效、错误恢复、禁用账号、会话替换及教师权限。

另用一个服务端和两个客户端 JAR 在本机联调，核对双端登录、空闲 34 秒后查询、一端退出、服务端重启后重新登录。读取线程上限 32，业务线程 4，服务端读取超时 30 秒，单帧上限 64 KiB。以上为配置值，尚未做机房跨机测试或并发容量测试。

**验收边界**　T01 已验证账号部分和教师专属班级查询。实际组卷权限、考试名单和入场校验随第二阶段建考实现。答题、续考、收卷和成绩发布尚未实现。
