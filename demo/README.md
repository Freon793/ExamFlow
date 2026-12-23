# ExamFlow 控制台演示

所有命令均在仓库根目录的 PowerShell 中执行。使用 JDK 17 或更高版本、MySQL 8.0.16 或更高版本。本机已初始化专用演示库时，直接按下节启动。新电脑先看文末的初始化说明。

## 启动和退出

本机专用脚本随本地运行目录保存，启动独立 MySQL 与服务端，正常退出时只关闭该实例。它依赖本机已有的数据库文件、配置和 MySQL 命令行工具，不随 Git 分发。

```powershell
.\runtime\start-defense.ps1
```

显示“ExamFlow 已启动”后，另开三个终端，分别执行下面的一条命令。每个终端采用独立暂存目录。断线后仍用相同命令重启该终端。

```powershell
java "-Dexamflow.home=runtime/teacher" -jar exam-client/target/exam-client.jar
java "-Dexamflow.home=runtime/lin" -jar exam-client/target/exam-client.jar
java "-Dexamflow.home=runtime/chen" -jar exam-client/target/exam-client.jar
```

各终端选 1 登录。密码和激活码在本机 `runtime/demo-accounts.txt` 中，初始化时随机生成。请在投屏前单独查看，避免把该文件、数据库配置或个人答卷打包提交。演示结束后客户端选 0 退出登录，再选 0 和 1 退出程序。服务端选 0 和 1 安全关闭。在考或有答卷待收时需等到收卷完成。

## 演示名单与题库

姓名均为虚构。学号由 `25145108` 加两位班号、两位班内序号组成。

| 身份 | 姓名 | 登录名 | 建议操作 |
|---|---|---|---|
| 教师 | 沈岚 | shenlan | 组卷、发布、监考和复核 |
| 软工2515班 | 林知夏 | 251451081501 | 主动交卷、查错题 |
| 软工2515班 | 陈亦舟 | 251451081502 | 暂离续考、到点收卷 |
| 软工2515班 | 陆思齐 | 251451081503 | 不入场，演示缺考 |
| 软工2516班 | 许嘉宁 | 251451081601 | 演示名单隔离 |
| 软工2516班 | 方沐阳 | 251451081602 | 备用考生 |
| 软工2516班 | 宋清禾 | 251451081603 | 首次选 2 注册，填写学号、姓名、一次性激活码和自设密码 |

[题库](questions.tsv)依据已有输入法项目中的数据库原理练习改编，重写了部分题干，补全干扰项和解析，省略了依赖图片与缺失表结构的题目。四章为事务管理、并发控制、查询与视图、数据完整性。每章包含单选、多选、判断各 2 题，共 24 题。题目归沈岚私有。预置草稿“数据库原理随堂测验”共 6 题，满分 20 分，未设置开考时间。

## 课堂演示顺序

1. **组卷。** 时间紧时直接使用预置草稿。若要展示算法，教师选 2，课程填“数据库原理”，题源选 1，章节留空，必考填 `事务特性,视图`，排除留空。单选 2 道每题 3 分，多选 2 道每题 5 分，判断 2 道每题 2 分，总分 20。进阶规则选 1，最低题量留空，难度填 45，容差填 5，难度分布留空，章节填 `事务管理:25,并发控制:25,查询与视图:25,数据完整性:25`，覆盖点填 `事务特性,视图,参照完整性`，覆盖率 100。看五份评分、实际偏差和两页试题，保存新草稿。
2. **发布。** 教师依次选 3、1，输入草稿编号，开考时间填本地当前时间之后约两分钟的整分钟，格式为 `yyyy-MM-dd HH:mm`。建议考试 3 分钟、提前候考 15 分钟、首次入场时限 3 分钟、最早交卷 0 分钟。班级填 `软工2515班`，增减名单留空。核对应考 3 人、待激活 0 人，确认发布并记下场次编号和版本。
3. **双人入场。** 两名学生各选 1 进入我的考试，输入场次编号，选 3 等待自动开考。对照题序和选项。随机排列偶尔相同属正常。教师选 5 查看进度。管理员选 0 会提示在考并取消关闭。
4. **答题与收卷。** 林知夏输入答案，按 T 检查题卡，按 S 再选 1 主动交卷。陈亦舟至少答一道并等待“已同步”，可按 Q 暂离后原机重新入场，再按 Q 退出答题并退出登录。到点后服务器按已同步记录收卷。陆思齐始终不入场。
5. **复核。** 截止后教师选 6，核对应考 3、实考 2、缺考 1，以及陈亦舟的离线异常。选 1 查原卷、2 查错题、4 查未答题。确认后选 3、1 统一发布。学生选 2 查回执与成绩，查看各题型得分、个人排列、错题及解析。教师通过场次管理选 3 归档，选 4 查看操作记录。

## 新电脑首次初始化

1. 在仓库根目录执行 `.\mvnw.cmd clean verify`，保留测试类目录。使用有建库建表权限的账号，从同一目录进入 MySQL 客户端并执行下列语句。

```sql
CREATE DATABASE examflow_demo CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
USE examflow_demo;
SOURCE exam-server/src/main/resources/schema.sql
```

2. 为专用应用账号授予该库的 SELECT、INSERT、UPDATE 权限。将 `config/server.example.properties` 复制为 `config/demo.local.properties`，把 JDBC URL 的库名改为 `examflow_demo`，填写本机 MySQL 端口、账号和密码。保持应用监听端口与 `config/client.properties` 一致。
3. 运行下列两条命令，随后按开头的客户端步骤登录。以后只需执行第二条启动服务端。

```powershell
java -cp "exam-server/target/test-classes;exam-server/target/exam-server.jar" examflow.server.service.PrepareDemo config/demo.local.properties
java -jar exam-server/target/exam-server.jar config/demo.local.properties
```

[初始化工具](../exam-server/src/test/java/examflow/server/service/PrepareDemo.java)仅在演示库使用，复用原生 JDBC、题目校验和组卷逻辑。已有班级、课程、同名教师或本地凭据文件时会拒绝覆盖。切换库之前保留原库对应的凭据文件。测试库 `examflow_test` 与演示库分开。跨电脑演示时需将服务端监听地址与客户端目标地址改为机房内网地址，数据库仍仅由服务端访问。当前通信为明文，仅用虚构数据在可信环境演示。
