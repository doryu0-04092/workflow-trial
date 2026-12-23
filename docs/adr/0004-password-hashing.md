# ADR 0004: パスワードの保存方式

## 状態

決定

## 背景

パスワードは、元に戻せない形（ハッシュ）にして保存する。ソルト（人ごとに混ぜる別の値）を付け、計算に時間がかかる方式にする（[認証認可の仕様書](../03-specification/auth.md)）。その方式を決める。

## 比べた案

| 案 | 分かったこと |
|---|---|
| Argon2id | [OWASP の Password Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)が挙げる方式。Java の土台（Spring Security）で使うには、追加の部品（BouncyCastle）が要る |
| bcrypt | PHP の既定。部品を足さずに使える。扱えるのは72バイトまで |
| PBKDF2 | Django の既定 |

## 決めたこと

Argon2id を使う。設定は、OWASP が示す最低の値とする。

| 設定 | 値 |
|---|---|
| メモリー | 19 MiB（m=19456） |
| 繰り返し | 2回（t=2） |
| 並列 | 1（p=1） |

- 追加の部品（BouncyCastle）を使う。
- 部品の設定には、この3つの値を明示する（部品の既定の値に任せない）。ソルトと出力の長さは、実装の段で決める。
- 照合には、Argon2id の照合の部品だけを使う。方式を見分けて照合する仕組み（`DelegatingPasswordEncoder`）は使わない。`{noop}` の印が付いた値を、そのままの文字として照合してしまうためである。
- 利用する人の一覧を起動のときに確かめるとき、ハッシュの方式と、この3つの値も確かめる。
- 照合を同時に行うのは、アプリの中で4件までにする（根拠なし。19 MiB × 4 で約76 MiB）。

## 理由

- OWASP の同じ資料に、"Argon2 was the winner of the 2015 Password Hashing Competition."、"Out of the three Argon2 versions, use the Argon2id variant since it provides a balanced approach to resisting both side-channel and GPU-based attacks." とある。
- 同じ資料は、bcrypt を "should only be used for password storage in legacy systems where Argon2 and scrypt are not available." としている。このシステムは新しく作るので、Argon2id を使える。
- [Spring Security の説明](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)に、"The current implementation of the Argon2PasswordEncoder requires BouncyCastle." とある。部品が1つ増えることは受け入れる。
