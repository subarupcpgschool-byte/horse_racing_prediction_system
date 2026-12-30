# HorseRacingPredictionSystem — 競馬予想システム統合版

## 構成
- Spring Boot 4.2.0 / Java 25（LTS）/ Gradle Wrapper 9.9.4 / PostgreSQL / Spring MVC / Thymeleaf
- フロントエンド・バックエンドは同一アプリ。Node.js、別フロントサーバー不要。
- 前回の horse_racing_2017_2026_A5MK2.zip の SQL で構築された horse_racing スキーマに読み取り接続。
- 新データ・ログは racing_app スキーマ。既存スキーマの削除・改変はしません。
- 対象は日本の競馬。海外データは履歴DBに保持されますが、画面の開催リストには表示しません。
- 画面: ダッシュボード（今日から7日間）、開催スケジュール（日付・前週・翌週）、レース詳細・結果・参考予想。
- 未収録開催・未取得オッズは未取得と表示し、架空データは初期状態でロードしません。

## 起動手順（Windows / PowerShell）
1. PostgreSQLを起動し、前回の A5MK2 ZIP の SQL をファイル名順にすべて実行したDBを用意します。
2. JDK 25をインストールし、JAVA_HOME を JDK 25 に設定。Gradle は同梱 Wrapper を使うため別途インストール不要です。
3. 本プロジェクトの直下で環境変数を設定します。

```powershell
# DBの接続先とユーザー名は application.properties に設定済みです。
# DBパスワードは安全のため環境変数から渡してください。
$credential = Read-Host "PostgreSQL password" -AsSecureString
$env:HORSE_DB_PASSWORD = [System.Net.NetworkCredential]::new("", $credential).Password
# 必要に応じて別のDBに切り替えられます:
# $env:HORSE_DB_URL="jdbc:postgresql://localhost:5432/horse_db"
# $env:HORSE_DB_USERNAME="postgres"
$env:SYNC_ENABLED="false"
./gradlew.bat clean test
./gradlew.bat bootRun
```

ブラウザで http://localhost:8080/ を開きます。起動時に schema.sql が racing_app を初回作成します。
DBユーザーには horse_racing への USAGE/SELECT、racing_app の作成・更新権限が必要です。
.env.example は設定例です。Spring Boot は単独の .env を自動読み込みしないので、環境変数を設定してください。

## 自動データ収集について（要接続）
現バージョンにJRA-VANやnetkeiba等との直接接続処理はありません。
JRA-VAN Data Lab. は JV-Link（Windows用COM）で認証・データ取得するサービスです。
別途許諾されたデータ提供サービス、または JV-Link を使用する自分の変換ブリッジから、
下記の正規化JSONを提供してください。JV-Linkへの直接接続・契約は今後の作業です。
単に環境変数を有効にしても、実際の競馬情報を取得する接続先がなければ更新できません。
API利用・再配布・商用利用条件は契約に応じて確認してください。

公式参照:
- https://developer.jra-van.jp/t/topic/49
- https://jravan.jp/dlb/
- https://jravan.jp/dlb/ddata.html

### HTTPフィード契約（自作ブリッジ / 許諾データAPI）
以下はこのアプリ独自のインターフェースであり、JRA-VANの公式APIではありません。
FEED_BASE_URL にブリッジのベースURLを設定。FEED_TOKEN があれば Authorization: Bearer を送ります。
日付は YYYY-MM-DD、日時は ISO-8601 UTC（例 2026-12-30T09:00:00Z）。
provider は取得元単位の固定文字列とし、各 horseKey / raceKey はその取得元で安定し一意であること。

| GET | 内容 | 期間 |
|---|---|---|
| /horses?from=...&through=... | 馬の新規・更新＋期間内の出馬表で未知の馬 | 過去14日〜当日 |
| /races?from=...&through=... | 開催・枠・馬番・騎手・出馬情報・任意オッズ | 過去14日〜30日先 |
| /results?from=...&through=... | 確定済み出走馬の結果（取消等も finishRaw に保持） | 過去14日〜当日 |
| /odds?from=...&through=... | 翌日開催の単勝オッズ観測値 | 翌日 |

各レスポンスはJSON配列。サンプルを feed-example/ に収録（すべて架空の動作確認データ）。
出馬表の馬は先に馬マスタに存在する必要があります。
races の status は SCHEDULED / FINAL / CANCELLED、entries の status は ENTERED / SCRATCHED / CANCELLED。
取消・中止は削除ではなくステータスを明示。race entries は差分更新を想定し、欠落値は取消を意味しません。
races の odds は省略可能な Odds 配列（odds.json と同じ形式）。
results は全確定結果を配信し、races の状態も FINAL へ更新してください。
legacyHorseId は前回DBで個体同一性が検証された場合だけ指定します（馬名だけの同一視はしません）。
未検証なら null。血統名は表示用です。既存の全馬・全出走履歴とのID対応表は別途作成が必要です。
空配列 [] は正常な対象なし、エラーはHTTP非2xxで返してください。
オッズ未発売の場合は空配列。本番提供元が日付の絞り込み・ページ集約を担います。

```powershell
$env:SYNC_ENABLED="true"
$env:FEED_MODE="http"
$env:FEED_BASE_URL="https://自分の許諾済みデータブリッジ"
$env:FEED_TOKEN="取得元のトークン"
$env:FEED_PROVIDER="jra-bridge"
$env:SYNC_ON_START="true"
./gradlew.bat bootRun
```

ローカルJSONフィードも接続可能（FEED_MODE=file / FEED_DIRECTORY=配置先）。
本番DBに架空の例を読み込まないでください。サンプルを試す場合は別のテストDBと別providerを使用し、レース・オッズ日付を更新してください。

## 毎日0時（日本時間）の処理
1. HORSES: 新馬・登録情報更新
2. SCHEDULE: 競馬開催、出馬、枠・馬番、騎手、任意オッズ
3. RESULTS: 開催済み結果を登録
4. TOMORROW_ODDS: 翌日開催分のオッズを取得
各処理は独立したトランザクション・ログで管理。主キーによるUPSERT、観測時刻別オッズ保存、PostgreSQLロックで重複実行を防止。
取得期間は既定で14日を再取得して訂正・短期停止を吸収します。長期停止や2022年以降の欠落補完には必要な期間を指定した再取得が別途必要です。
0時点で発売されていないオッズは取得できません。必要に応じて日中の追加更新を設計してください。
SYNC_ON_START=true で起動直後に同じ更新を実行（テスト・再取得用）。
本プロセスが0時に起動していることが条件です。Cloud Runにそのままデプロイしてスケールゼロになると実行されません。
常時稼働環境、または外部スケジューラからバッチを起動する運用が必要です。
UIは認証未実装の内部利用向け。インターネットへの公開前に認証、TLS、アクセス制限を追加してください。

## 予想ロジック
参考スコア = 60% 直近最大10走の着順評価 + 20% 同競馬場 + 20% 距離差200m以内
着順評価: 1着=1.0、2〜3着=.75、4〜5着=.45、それ以外=.15。各要素を中立事前値0.5へ3走分平滑化。
参考スコアは100点満点の比較指標で勝率・期待収益ではありません。
予想対象日より前の数値着順だけを対象にし、同日・未来・対象レースの結果は使用しません。
出走データのない馬は「データ不足」、取消馬はスコアなし。勝率の校正・バックテストは未実施です。
父母・負傷履歴・調教・展開・馬場・騎手統計はこの初期スコアの説明変数に未導入。今後追加できます。

## Docker
docker build -t racing-forecast .
docker run --rm -p 8080:8080 --env-file .env racing-forecast
コンテナから接続できるPostgreSQLのホスト名をHORSE_DB_URLに設定してください。
.envはコミットしないでください。

## 検証状況
Gradle WrapperのJAR、Gradle・DB設定値、例示JSON、SQLの非破壊的な構造、ZIPの整合性を静的に確認。この作業環境にはJDK 25・Gradle本体・PostgreSQLがないためJavaテスト、Spring Boot全体のビルド、実DB接続、実データ取得、ブラウザ表示は未検証です。指定のリモートDBに接続したりデータを変更したりしていません。
元のデータセットは別途必要（ZIPに再同梱していません）。


## 添付プロジェクトとの統合
- パッケージ名 urabus.horse、アプリ起動クラス HorseRacingPredictionSystemApplication、Gradle Wrapper 9.9.4、WAR形式を維持しました。
- Spring Bootを3.5.16から4.2.0へ変更（以前の予想システムと統一し、Gradle 9.x、Jackson 3およびBoot 4のモジュール型starterに対応）。
- MVC・JDBC・Thymeleaf・RESTクライアント・PostgreSQLドライバーを使用。未使用のBatch、Data JDBC、Lombok、個別テストstarterは削除しました。定期処理はSpring Schedulerを使用します。
- WAR構成を維持し、bootWarで実行可能WARを生成します。外部Tomcat利用時はServlet 6.1対応のTomcat 11等が必要です。

### DB設定
src/main/resources/application.properties の spring.datasource.horse-db.* を HorseDataSourceConfiguration が読み込み、HikariDataSource にバインドしています。
指定のホスト、ポート、データベース名、ユーザー名、ドライバーを既定値として設定し、パスワードのみ HORSE_DB_PASSWORD で渡します。
PostgreSQLではMySQL用の serverTimezone URLパラメータを使わず、Hikari接続初期化SQL SET TIME ZONE 'Asia/Tokyo' でセッションのタイムゾーンを設定します。
指定の show-sql=true 相当として JdbcTemplate のSQLログを既定でDEBUGにしています。HORSE_DB_SQL_LOG_LEVEL=INFO で停止できます。SQLパラメータ値を出力するTRACEは有効にしないでください。
DB_INIT_MODE=always（既定）で schema.sql が初回実行されます。初期化スクリプトを別途適用している場合は DB_INIT_MODE=never を指定できます。
公開ホストへのDB接続では通信暗号化および接続元制限を推奨します。TLS証明書とホスト名を確認できる環境では sslmode=verify-full 等を設定してください。パスワードをGitに登録しないでください。

### ビルド・実行
```powershell
./gradlew.bat clean test bootWar
java -jar build/libs/horse-racing.war
```
Linux/macOSでは ./gradlew clean test bootWar を実行します。
テスト用のコンテキストではリモートDBではなくローカルの未使用ポートを設定し、SQL初期化と同期を停止しています（実DB接続試験ではありません）。


### パッケージ移行・起動エラー修正
- 全Javaソースとテストを urabus.horse に移行しました。
- 専用設定クラス SyncSettingsConfiguration に @EnableConfigurationProperties(SyncSettings.class) を明示して、
  racing.sync.* の設定をSyncSettingsレコードへ登録・バインドします。
- Gradle の mainClass を urabus.horse.HorseRacingPredictionSystemApplication に明示しました。
- 旧パッケージを残さないよう、古いプロジェクトに単純に上書きせず新しいフォルダーへ展開してください。
  既存フォルダーへ反映するときは旧 src/main/java/com/example/demo と src/test/java/com/example/demo
  を除去し、IDEの起動構成を新パッケージへ更新してください。
- 旧クラスやビルドキャッシュを除去してから起動します（Windows PowerShell）:
  ```powershell
  .\gradlew.bat --stop
  .\gradlew.bat clean test
  .\gradlew.bat bootRun
  ```
  DBパスワードは前述の HORSE_DB_PASSWORD を指定してください。
- SyncSettingsが1個だけ登録されて設定が正しくバインドされ、FeedClientが生成されることを検査するテストを追加しました。
  JDK 25とGradle本体がないこの作業環境ではビルド・テスト実行は未実施です。

### 最新基準ソース（2026-12-30）
この版はユーザー提供の springboot_horse(2).zip を基準にしています。従来の RacingForecast や旧 springboot_horse.zip は基準にしません。
実際のパッケージは urabus.horse のみです。添付内に混在していた旧プロジェクトのZIPを除去し、再混入を .gitignore で防ぎます。
SyncSettingsConfiguration を独立した設定クラスとし、設定プロパティ登録を1箇所に統一しました。
従来のメインクラス・Gradle mainClass・DB設定・WAR形式・実装済み画面・日次処理は維持しています。
旧 com.example.demo のエラーが引き続き出る場合は、古いプロジェクト／起動構成を参照しているため、新しいフォルダーに本ZIPを展開し、IDEで Gradle を再読み込みしてから urabus.horse.HorseRacingPredictionSystemApplication を実行してください。
```powershell
.\gradlew.bat --stop
.\gradlew.bat clean test --tests urabus.horse.SyncSettingsConfigurationTest
.\gradlew.bat bootRun
```
SyncSettingsConfigurationTest は外部DBや競馬データ取得元に接続せず、設定値のバインドのみを確認します。
本環境ではJDK 25及びGradle本体がないため実ビルド・テストは未実施です。
