# Media Systems

様々なメディアをゲーム内で再生可能にするMod

## 対応環境

- Minecraft 1.21.1 / NeoForge 21.1・Fabric / Java 21
- Minecraft 1.20.1 / Forge・Fabric / Java 17
- Fabric 版には Fabric API が必要です。

再生・共有用の外部ツールは手動で導入してください。[導入方法と共有時の注意事項](INSTALLATION.md) に必要なツールと設定方法をまとめています。

## 2.0.0 の投光器と街灯

[Create: Large Lights](https://github.com/jinsh1228/Create-Large-Lights) の機能を本体に統合しました。Create を導入していない環境でも使えます。

- 投光器と大型投光器はレッドストーン信号の強さで調光できます。素手の右クリックで照射角を切り替え、Shift＋右クリックの後に照らしたい場所を右クリックして向きを決めます。器具をもう一度指定するとキャンセルします。
- 調整用スパナで照明制御卓を選び、投光器を右クリックすると接続できます。舞台灯とはグループを分けてください。投光器のページでは、明るさや照射角、実際のブロック照度、4つのシーン、フェードと時刻別のタイマーを設定できます。
- 街灯は暗くなると自動点灯します。調整用スパナで右クリックするとレッドストーン専用に切り替えられます。照度計を手に持つと周囲の暗い場所を確認できます。
- 照明は光源ブロックを置かずにブロック照度に反映され、敵の出現や作物の成長に影響します。サーバー全体で無効にするには `/ms config realLight false` を使います。シェーダーパックの使用時などは描画が簡略化されます。

### 旧版から移行する場合（NeoForge 1.21.1）

ワールドと設定をバックアップし、クライアントとサーバーの両方で旧 Large Lights の JAR を外して Media Systems を更新してください。既存ワールドで Create のブロックを使用している場合は Create を残してください。

旧ブロック、アイテム、照明制御卓の接続と設定は読み込み時に引き継がれます。`config` またはワールドの `serverconfig` にある `create_large_lights-server.toml` の `realLight` は、対応する `cms-server.toml` に設定がない場合に移行します。旧版へ戻す場合は更新前のワールドと MOD 構成を一緒に復元してください。

## ビルド

```bash
./gradlew build
```

## ライセンス

このプロジェクトは[MIT License](./LICENSE)で公開されています。

Large Lights に由来するコードと素材は jinjinkitakita 氏の [MIT License](./src/main/resources/META-INF/licenses/Create-Large-Lights-MIT.txt) に基づいて利用しています。
