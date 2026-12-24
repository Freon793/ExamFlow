# 数据库 ER 图与字段约束

在线考试与题库系统

[控制台原型与业务流程](控制台原型与业务流程.md) · [系统设计说明书](系统设计说明书.md)

<a id="p07"></a>

## P07　系统实体关系总览

数据库拟设计 12 张表和 18 组外键关联。P07 说明表间关系，P08 和 P09 列出字段与约束。各表均以 `id` 为主键。

```mermaid
erDiagram
    class_group["班级"]
    user_account["账号"]
    course["课程"]
    knowledge["知识点"]
    question["试题"]
    exam_event["场次变更记录"]
    exam["考试场次"]
    exam_member["名单快照"]
    paper["试卷"]
    attempt["答卷"]
    paper_item["试题快照"]
    attempt_item["个人题项"]
    class_group |o--o{ user_account : "包含"
    course ||--o{ knowledge : "设置"
    user_account ||--o{ question : "维护"
    knowledge ||--o{ question : "关联"
    user_account ||--o{ exam : "组织"
    course ||--o{ exam : "开设"
    exam ||--o| paper : "配置"
    paper ||--|{ paper_item : "包含"
    question ||--o{ paper_item : "生成"
    knowledge ||--o{ paper_item : "关联"
    exam ||--o{ exam_member : "冻结"
    user_account ||--o{ exam_member : "列入"
    exam_member ||--o| attempt : "生成"
    paper ||--o{ attempt : "用于"
    attempt ||--|{ attempt_item : "包含"
    paper_item ||--o{ attempt_item : "对应"
    exam ||--o{ exam_event : "留存"
    user_account ||--o{ exam_event : "操作"
```

### 外键与关联数量

表中“主表”指被引用的表，外键位于引用表。以班级和账号为例，一个班级可以包含多个学生账号。每名学生必须归属一个班级，教师账号不关联班级。管理员使用服务端本机控制台，不单独设置管理员账号表。

`1` 表示恰好一个，`0..1` 表示零个或一个，`0..N` 表示零个或多个，`1..N` 表示至少一个。

| 主表 | 引用表 | 外键 | 每条主记录对应的引用记录数 | 每条引用记录对应的主记录数 |
| --- | --- | --- | --- | --- |
| 班级 | 账号 | `user_account.class_id` | 0..N | 0..1 |
| 课程 | 知识点 | `knowledge.course_id` | 0..N | 1 |
| 账号 | 试题 | `question.owner_id` | 0..N | 1 |
| 知识点 | 试题 | `question.main_kid` | 0..N | 1 |
| 账号 | 考试场次 | `exam.teacher_id` | 0..N | 1 |
| 课程 | 考试场次 | `exam.course_id` | 0..N | 1 |
| 考试场次 | 试卷 | `paper.exam_id` | 0..1 | 1 |
| 试卷 | 试题快照 | `paper_item.paper_id` | 1..N | 1 |
| 试题 | 试题快照 | `paper_item.question_id` | 0..N | 1 |
| 知识点 | 试题快照 | `paper_item.main_kid` | 0..N | 1 |
| 考试场次 | 名单快照 | `exam_member.exam_id` | 0..N | 1 |
| 账号 | 名单快照 | `exam_member.student_id` | 0..N | 1 |
| 名单快照 | 答卷 | `attempt.member_id` | 0..1 | 1 |
| 试卷 | 答卷 | `attempt.paper_id` | 0..N | 1 |
| 答卷 | 个人题项 | `attempt_item.attempt_id` | 1..N | 1 |
| 试题快照 | 个人题项 | `attempt_item.paper_item_id` | 0..N | 1 |
| 考试场次 | 场次变更记录 | `exam_event.exam_id` | 0..N | 1 |
| 账号 | 场次变更记录 | `exam_event.teacher_id` | 0..N | 1 |

教师组织考试并维护试题。每条场次变更记录关联一名教师和一场考试。

图中数量约束应结合业务阶段理解。

- `paper.exam_id` 唯一，限制每个场次至多对应一份试卷。保存草稿时，系统应在同一事务中创建场次、试卷和至少一条试题快照。
- 草稿尚无名单记录，发布时名单不能为空，且每名学生只能出现一次。首次入场才创建答卷和个人题项。截止时未入场的学生只保留名单记录，统计为缺考。
- 外键和唯一约束限制引用对象及重复记录。试卷至少包含一道题、答卷包含本卷全部题项等规则，由业务层在创建时保证。

<a id="p08"></a>

## P08　账号、课程与题库实体关系

学生档案和登录账号共用 `user_account`，学生的 `login_name` 为学号。下表和 P09 中，括号内的多个字段共同构成一项唯一约束。

| 实体与表名 | 外键 | 唯一约束 | 其他主要字段 |
| --- | --- | --- | --- |
| 班级<br>`class_group` | — | `name` | — |
| 账号<br>`user_account` | `class_id`（教师为空，学生必填） | `login_name` | `name`, `role`, `status`<br>`password_hash`, `activation_hash` |
| 课程<br>`course` | — | `name` | — |
| 知识点<br>`knowledge` | `course_id` | (`course_id`, `chapter`, `name`) | `chapter`, `name` |
| 试题<br>`question` | `owner_id`（贡献教师）<br>`main_kid`（主知识点） | — | `kind`, `stem`, `answer_key`<br>`opt_a`, `opt_b`, `opt_c`, `opt_d`<br>`explanation`, `level`, `scope`<br>`shuffle_ok`, `enabled`, `deleted`<br>`revision` |
| 场次变更记录<br>`exam_event` | `exam_id`, `teacher_id` | — | `happened_at`, `action_name`, `detail` |

同一门课程内，章节与知识点名称的组合唯一。组卷只统计试题的主知识点。

场次变更记录通过 `exam_id` 引用 P09 的考试场次，通过 `teacher_id` 引用教师账号。

<a id="p09"></a>

## P09　考试、试卷与个人答卷实体关系

保存草稿时复制题目内容及版本。发布时再次核对来源题，冻结试卷并保存名单快照。首次入场时保存个人题序及选项映射。

| 实体与表名 | 外键 | 唯一约束 | 其他主要字段 |
| --- | --- | --- | --- |
| 考试场次<br>`exam` | `teacher_id`, `course_id` | — | `title`, `start_at`, `duration_min`<br>`state`, `shuffle_mode`, `cancel_reason`<br>`wait_min`, `late_min`, `early_min` |
| 名单快照<br>`exam_member` | `exam_id`, `student_id` | (`exam_id`, `student_id`) | `name_copy`, `class_copy` |
| 试卷<br>`paper` | `exam_id` | `exam_id` | `version`, `total`, `frozen`<br>`rule_summary` |
| 答卷<br>`attempt` | `member_id`<br>`paper_id` | `member_id` | `state`, `started_at`, `submitted_at`<br>`submit_kind`, `score`<br>`session_ver`, `device`, `abnormal` |
| 试题快照<br>`paper_item` | `paper_id`, `question_id`<br>`main_kid` | (`paper_id`, `seq`)<br>(`paper_id`, `question_id`) | `seq`, `revision`, `points`, `kind`<br>`stem`, `opt_a` 至 `opt_d`, `answer_key`<br>`explanation`, `level`<br>`shuffle_ok` |
| 个人题项<br>`attempt_item` | `attempt_id`, `paper_item_id` | (`attempt_id`, `display_no`)<br>(`attempt_id`, `paper_item_id`) | `display_no`, `option_order`<br>`answer`, `revision`, `earned` |

### 跨表一致性约束

- **试卷与题目**　同一试卷中的题号和来源题编号分别唯一。发布后修改题库原题，不得改变已冻结的题干、选项或答案。
- **名单与答卷**　`attempt.member_id` 唯一。答卷引用的试卷与名单记录必须属于同一场考试，续考应复用原答卷。
- **答卷与题项**　每个个人题项必须引用本卷的试题快照。同一答卷内展示题号不重复，同一道快照题只能出现一次。
- **收卷与回执**　收卷事务应同时写入逐题得分、总分、提交时间和提交方式。提交后冻结答案与得分，使用答卷的 `id` 作为回执号，无需另设回执表。
