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
