# ADR 0002: メール送信のサービス

## 状態

決定

## 背景

このシステムは、承認か却下が決まったら、決めた宛先にメールで知らせる。メールを自分で送る仕組みは持たず、外のメール送信のサービスを使う。

## 比べた候補

| 候補 | 分かったこと |
|---|---|
| Resend | HTTPS の API で呼べる。Java の部品（resend-java）がある。無料の範囲がある |
| SendGrid | 無料で使えるのは60日の試用だけ。無料のメールアドレスを送信元にすると、なりすまし対策の仕組み（DMARC）の注意がある |
| Mailgun | ドメインなしで送れるかを読み取れなかった |
| Brevo | ドメインなしで送れるかを読み取れなかった |

## 決めたこと

- Resend を、HTTPS の API で、Java の部品（resend-java）を使って呼ぶ。
- この試運転では、ドメインを登録しない。送れる宛先は、サービスのアカウントに登録したメールアドレスだけで、ほかの宛先は拒まれる。送信元は、サービスが用意する試験用の送信元とする。
- 知らせのメールは、設定で渡す決めた1つの宛先（運用する人が受け取るアドレス）に送る。利用する人のメールアドレスは、送り先に使わない。申請者は、結果を画面で確かめる。
- 自分のドメインを登録したときは、利用する人のメールアドレスあてに戻せる。
- メール送信は、専用の部品と、そのインターフェース（呼び方だけを決めて、中身を持たないもの）を通して使う。テストでは、本物のメールを送らない。
- API の鍵と宛先は、Secret Manager に置く。

## 理由

- 宛先を決めた1つにするのは、独自のドメインを登録しないので、送れる宛先が、サービスのアカウントに登録したアドレスに限られるためである。
- ドメインなしで、登録したアドレスに送る範囲なら、試運転の確認（知らせが届くこと）ができる。
- 無料の範囲がある。[料金](https://resend.com/pricing)の Free は、月3,000通、日100通である。[利用規約](https://resend.com/legal/terms-of-service)に "You are not required to provide billing information to use the Free Tier." とある。
- 宛先の制限は、[エラーの一覧](https://resend.com/docs/api-reference/errors)の 403 "You can only send testing emails to your own email address" による。ドメインの登録は、[ドメインの説明](https://resend.com/docs/dashboard/domains/introduction)による。
- Java の部品は、[Java で送る手引き](https://resend.com/docs/send-with-java)にある（`com.resend:resend-java`）。
- 手元では、Java 21.0.11 と resend-java 4.35.0 で、部品の組み立てまでを確かめた（送信はしていない）。実際の送信は、実装のときに確かめる。
- Cloud Run は、特別な設定がなくても外のインターネットに出られる（[固定の送信元アドレスの手引き](https://docs.cloud.google.com/run/docs/configuring/static-outbound-ip) "By default, Cloud Run workloads connect to external endpoints on the internet using a regional pool of dynamic IP addresses"）。
- インターフェースを通して使うので、サービスを替えるときは、部品の差し替えで済む。

## 受け入れること

- 知らせの宛先の人は、すべての申請の番号、金額、内容、結果、扱った日時と、関わった人の表示の名前と番号を受け取る。宛先を運用する人のアドレスにすることで受け入れる。同じ中身は、メール送信のサービスにも渡る。
