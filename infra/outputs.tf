output "github_actions_role_arn" {
  description = "GitHub Actions firmware release が assume する IAM ロール ARN（GitHub Variables AWS_ROLE_ARN に設定）"
  value       = aws_iam_role.github_actions_firmware.arn
}

output "iot_endpoint" {
  description = "IoT Core の MQTT エンドポイント（デバイスに設定する）"
  value       = data.aws_iot_endpoint.main.endpoint_address
}

output "api_endpoint" {
  description = "データ取得 API のエンドポイント"
  value       = aws_apigatewayv2_stage.main.invoke_url
}

output "s3_bucket" {
  description = "センサーデータ保存バケット名"
  value       = aws_s3_bucket.main.bucket
}

output "web_url" {
  description = "管理Web ページの URL"
  value       = "https://${local.web_domain}"
}

output "firmware_bucket" {
  description = "OTA ファームウェア配置先バケット名"
  value       = aws_s3_bucket.firmware.bucket
}

output "archive_bucket" {
  description = "compaction前raw小ファイルの退避先バケット名（90日で自動削除）"
  value       = aws_s3_bucket.archive.bucket
}

output "firmware_base_url" {
  description = "OTA ファームウェア配置先ベース URL"
  value       = "https://${aws_s3_bucket.firmware.bucket}.s3.${var.aws_region}.amazonaws.com"
}

output "iot_policy_name" {
  description = "デバイス共通 IoT ポリシー名（プロビジョニング時に使用）"
  value       = aws_iot_policy.device.name
}

output "web_bucket" {
  description = "Web 静的ファイル用 S3 バケット名"
  value       = aws_s3_bucket.web.bucket
}

output "cognito_user_pool_id" {
  description = "Cognito User Pool ID（ユーザー追加時に使用）"
  value       = aws_cognito_user_pool.main.id
}

output "cognito_client_id" {
  description = "Cognito App Client ID"
  value       = aws_cognito_user_pool_client.web.id
}

output "cognito_login_url" {
  description = "Cognito Hosted UI のログイン URL"
  value       = "${local.cognito_domain_base}/login?client_id=${aws_cognito_user_pool_client.web.id}&response_type=token&scope=openid+email+profile&redirect_uri=https://${local.web_domain}"
}

output "cognito_mobile_client_id" {
  description = "Cognito モバイル用 App Client ID（Flutterアプリに埋め込む）"
  value       = aws_cognito_user_pool_client.mobile.id
}

output "cognito_domain" {
  description = "Cognito Hosted UI ドメイン（Google Cloud ConsoleのリダイレクトURI設定に使用。AppAuthのissuerには使えない、cognito_user_pool_idベースのissuer URLを使うこと）"
  value       = local.cognito_domain_base
}

# ─── car_mcp（mnemosyne向けMCPサーバ）への接続情報。mnemosyne側の設定にそのまま使う ───

output "car_mcp_url" {
  description = "car_mcpのMCPエンドポイント（Streamable HTTP）"
  value       = "${aws_apigatewayv2_api.main.api_endpoint}/mcp"
}

output "car_mcp_token_endpoint" {
  description = "mnemosyneがclient_credentialsでアクセストークンを取るCognitoのトークンエンドポイント"
  value       = "https://${aws_cognito_user_pool_domain.main.domain}.auth.${var.aws_region}.amazoncognito.com/oauth2/token"
}

output "car_mcp_scope" {
  description = "トークン要求時に指定するスコープ"
  value       = local.car_mcp_scope
}

output "car_mcp_client_id" {
  value = aws_cognito_user_pool_client.car_mcp.id
}

output "car_mcp_client_secret" {
  value     = aws_cognito_user_pool_client.car_mcp.client_secret
  sensitive = true
}

# ─── car_dashboard（家のサーバー向け 電池の時系列API）への接続情報。トークンの取得先は car_mcp_token_endpoint と同じ ───

output "car_dashboard_url" {
  value = "${aws_apigatewayv2_api.main.api_endpoint}/dashboard/battery"
}

output "dashboard_share_url" {
  description = "家のサーバーがダッシュボードの文を置き、家の外の端末が読む所"
  value       = "${aws_apigatewayv2_api.main.api_endpoint}/dashboard/latest"
}

output "car_dashboard_scope" {
  description = "トークン要求時に指定するスコープ"
  value       = local.car_dashboard_scope
}

output "car_dashboard_client_id" {
  value = aws_cognito_user_pool_client.car_dashboard.id
}

output "car_dashboard_client_secret" {
  value     = aws_cognito_user_pool_client.car_dashboard.client_secret
  sensitive = true
}
