-- 役割: 利用する人の表(テーブル定義書の users)。置くのは、整合を守る制約だけ。
CREATE TABLE users (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    login_name VARCHAR(100) NOT NULL UNIQUE CHECK (login_name <> ''),
    display_name TEXT NOT NULL CHECK (display_name <> ''),
    email TEXT NOT NULL CHECK (email <> ''),
    password_hash TEXT NOT NULL CHECK (password_hash <> ''),
    is_applicant BOOLEAN NOT NULL,
    is_approver BOOLEAN NOT NULL,
    failed_login_count INTEGER NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until TIMESTAMP WITH TIME ZONE,
    CHECK (is_applicant OR is_approver)
);
