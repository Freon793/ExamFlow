-- 在已选中的数据库中按外键依赖顺序创建 12 张表。已有同名表保持不变。
CREATE TABLE IF NOT EXISTS class_group (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS user_account (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    login_name VARCHAR(32) NOT NULL UNIQUE,
    name VARCHAR(64) NOT NULL,
    role ENUM('TEACHER', 'STUDENT') NOT NULL,
    class_id BIGINT,
    status ENUM('PENDING', 'ACTIVE', 'DISABLED') NOT NULL,
    password_hash VARCHAR(160),
    activation_hash VARCHAR(160),
    FOREIGN KEY (class_id) REFERENCES class_group(id),
    CHECK ((role = 'STUDENT' AND class_id IS NOT NULL)
        OR (role = 'TEACHER' AND class_id IS NULL AND status <> 'PENDING')),
    CHECK ((status = 'PENDING' AND activation_hash IS NOT NULL AND password_hash IS NULL)
        OR (status = 'ACTIVE' AND activation_hash IS NULL AND password_hash IS NOT NULL)
        OR status = 'DISABLED')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS course (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS knowledge (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    course_id BIGINT NOT NULL,
    chapter VARCHAR(64) NOT NULL,
    name VARCHAR(64) NOT NULL,
    UNIQUE (course_id, chapter, name),
    FOREIGN KEY (course_id) REFERENCES course(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS question (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    owner_id BIGINT NOT NULL,
    main_kid BIGINT NOT NULL,
    kind ENUM('SINGLE','MULTIPLE','JUDGE') NOT NULL,
    stem TEXT NOT NULL,
    opt_a VARCHAR(150), opt_b VARCHAR(150), opt_c VARCHAR(150), opt_d VARCHAR(150),
    answer_key VARCHAR(4) NOT NULL,
    explanation TEXT NOT NULL,
    level TINYINT NOT NULL CHECK (level BETWEEN 1 AND 5),
    scope ENUM('PRIVATE','PUBLIC') NOT NULL,
    shuffle_ok BOOLEAN NOT NULL,
    enabled BOOLEAN NOT NULL,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    revision INT NOT NULL DEFAULT 1,
    INDEX (main_kid, kind, enabled),
    FOREIGN KEY (owner_id) REFERENCES user_account(id),
    FOREIGN KEY (main_kid) REFERENCES knowledge(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS exam (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    teacher_id BIGINT NOT NULL,
    course_id BIGINT NOT NULL,
    title VARCHAR(80) NOT NULL,
    state VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
    start_at DATETIME(3),
    duration_min INT CHECK (duration_min > 0),
    wait_min INT, late_min INT, early_min INT,
    shuffle_mode VARCHAR(20) NOT NULL DEFAULT 'BY_KIND',
    cancel_reason VARCHAR(200),
    INDEX (state, start_at),
    FOREIGN KEY (teacher_id) REFERENCES user_account(id),
    FOREIGN KEY (course_id) REFERENCES course(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS paper (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    exam_id BIGINT NOT NULL UNIQUE,
    version INT NOT NULL DEFAULT 1,
    total INT NOT NULL CHECK (total > 0),
    rule_summary TEXT NOT NULL,
    frozen BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (exam_id) REFERENCES exam(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS paper_item (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    paper_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    revision INT NOT NULL,
    seq INT NOT NULL,
    points INT NOT NULL CHECK (points > 0),
    kind VARCHAR(12) NOT NULL,
    stem TEXT NOT NULL,
    opt_a VARCHAR(150), opt_b VARCHAR(150), opt_c VARCHAR(150), opt_d VARCHAR(150),
    answer_key VARCHAR(4) NOT NULL,
    explanation TEXT NOT NULL,
    main_kid BIGINT NOT NULL,
    level TINYINT NOT NULL,
    shuffle_ok BOOLEAN NOT NULL,
    UNIQUE (paper_id, question_id),
    UNIQUE (paper_id, seq),
    FOREIGN KEY (paper_id) REFERENCES paper(id),
    FOREIGN KEY (question_id) REFERENCES question(id),
    FOREIGN KEY (main_kid) REFERENCES knowledge(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS exam_member (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    exam_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    name_copy VARCHAR(64) NOT NULL,
    class_copy VARCHAR(64) NOT NULL,
    UNIQUE (exam_id, student_id),
    INDEX (student_id, exam_id),
    FOREIGN KEY (exam_id) REFERENCES exam(id),
    FOREIGN KEY (student_id) REFERENCES user_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS attempt (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    member_id BIGINT NOT NULL UNIQUE,
    paper_id BIGINT NOT NULL,
    device CHAR(36) NOT NULL,
    session_ver INT NOT NULL DEFAULT 1,
    state VARCHAR(16) NOT NULL DEFAULT 'ANSWERING',
    started_at DATETIME(3) NOT NULL,
    submitted_at DATETIME(3),
    submit_kind VARCHAR(16),
    score DECIMAL(8,2),
    abnormal BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (member_id) REFERENCES exam_member(id),
    FOREIGN KEY (paper_id) REFERENCES paper(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS attempt_item (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    attempt_id BIGINT NOT NULL,
    paper_item_id BIGINT NOT NULL,
    display_no INT NOT NULL,
    option_order VARCHAR(4) NOT NULL,
    answer VARCHAR(4) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    earned DECIMAL(8,2),
    UNIQUE (attempt_id, display_no),
    UNIQUE (attempt_id, paper_item_id),
    FOREIGN KEY (attempt_id) REFERENCES attempt(id),
    FOREIGN KEY (paper_item_id) REFERENCES paper_item(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS exam_event (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    exam_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    happened_at DATETIME(3) NOT NULL,
    action_name VARCHAR(32) NOT NULL,
    detail VARCHAR(240) NOT NULL,
    INDEX (exam_id, id),
    FOREIGN KEY (exam_id) REFERENCES exam(id) ON DELETE CASCADE,
    FOREIGN KEY (teacher_id) REFERENCES user_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
