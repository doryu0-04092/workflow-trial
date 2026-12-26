-- 役割: 申請の表(テーブル定義書の applications)。置くのは、整合を守る制約だけ。
CREATE TABLE applications (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    applicant_id BIGINT NOT NULL REFERENCES users (id),
    amount INTEGER NOT NULL CHECK (amount BETWEEN 1 AND 1000000),
    -- 空白だけ(空を含む)を拒む: 空白でない文字が1つはあること。
    -- U&'...' は、\ と4桁の16進で文字を書く形。並べた28文字は、アプリの確かめ(InputRules.isSpace)と同じ範囲
    content VARCHAR(200) NOT NULL CHECK (REGEXP_LIKE(content,
        U&'[^\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000]')),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    handled_by BIGINT REFERENCES users (id),
    handled_at TIMESTAMP WITH TIME ZONE,
    -- 申請中は扱った承認者と日時が空、ほかの状態は両方が必須
    CHECK ((status = 'PENDING' AND handled_by IS NULL AND handled_at IS NULL)
        OR (status <> 'PENDING' AND handled_by IS NOT NULL AND handled_at IS NOT NULL))
);

-- 自分の申請の一覧を、申請者で絞って読むため
CREATE INDEX applications_applicant_id ON applications (applicant_id, id);
