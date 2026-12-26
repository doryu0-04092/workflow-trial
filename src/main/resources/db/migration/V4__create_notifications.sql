-- 役割: 知らせの表(テーブル定義書の notifications)。置くのは、整合を守る制約だけ。
CREATE TABLE notifications (
    -- 知らせは申請ごとに1件までなので、申請の番号を主キーにする
    application_id BIGINT PRIMARY KEY REFERENCES applications (id),
    status TEXT NOT NULL CHECK (status IN ('UNSENT', 'SENT', 'FAILED')),
    send_count INTEGER NOT NULL DEFAULT 0 CHECK (send_count >= 0),
    next_send_at TIMESTAMP WITH TIME ZONE,
    -- 未送信は次に送る時刻が必須、ほかの状態は空
    CHECK ((status = 'UNSENT' AND next_send_at IS NOT NULL)
        OR (status <> 'UNSENT' AND next_send_at IS NULL))
);
