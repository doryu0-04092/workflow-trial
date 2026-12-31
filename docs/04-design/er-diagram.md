# ER図: 経費の申請と承認

言葉の意味は、[用語集](../glossary.md)にまとめる。
この資料は、データの表と、表どうしのつながりを示す。列の意味と制約は、[テーブル定義書](tables.md)にまとめる。

## 図

```mermaid
erDiagram
    users ||--o{ applications : "申請する"
    users |o--o{ applications : "扱う"
    applications ||--o| notifications : "知らせる"
    SPRING_SESSION ||--o{ SPRING_SESSION_ATTRIBUTES : "中身を持つ"

    users {
        bigint id PK
        varchar login_name UK
        text display_name
        text email
        text password_hash
        boolean is_applicant
        boolean is_approver
        integer failed_login_count
        timestamptz locked_until
    }

    applications {
        bigint id PK
        bigint applicant_id FK
        integer amount
        varchar content
        text status
        bigint handled_by FK
        timestamptz handled_at
        timestamptz applied_at
    }

    notifications {
        bigint application_id PK, FK
        text status
        integer send_count
        timestamptz next_send_at
    }

    SPRING_SESSION {
        char PRIMARY_ID PK
        char SESSION_ID UK
        bigint CREATION_TIME
        bigint LAST_ACCESS_TIME
        integer MAX_INACTIVE_INTERVAL
        bigint EXPIRY_TIME
        varchar PRINCIPAL_NAME
    }

    SPRING_SESSION_ATTRIBUTES {
        char SESSION_PRIMARY_ID PK, FK
        varchar ATTRIBUTE_NAME PK
        bytea ATTRIBUTE_BYTES
    }
```

## つながり

| つながり | 意味 |
|---|---|
| users と applications（申請する） | 1人の利用する人は、0件以上の申請を出す。申請を出した人は、必ず1人である。 |
| users と applications（扱う） | 1人の承認者は、0件以上の申請を扱う。申請中の申請には、扱った承認者がない。 |
| applications と notifications | 1件の申請には、知らせが0件か1件ある。承認か却下をしたときに1件できる。 |
| SPRING_SESSION と SPRING_SESSION_ATTRIBUTES | 1つのログインの状態は、0個以上の中身を持つ。 |

SPRING_SESSION は、ほかの表との結び付きの制約を持たない。
