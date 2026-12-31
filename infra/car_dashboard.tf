# ─── car_dashboard（家のサーバー向け 電池の時系列API、読み取り専用） ───────────
# 家のサーバーが GET /dashboard/battery を定期的に呼び、電子ペーパー端末に渡す。
# コードと実行ロールはcar_mcp（car_mcp.tf）と共用し、入口（dashboard.py）と認証だけを分ける。
# Cognitoのクライアント・スコープ・Authorizerが別なので、mnemosyneのトークンでは呼べず、
# こちらのトークンで /mcp や既存ルートも呼べない。

locals {
  car_dashboard_scope       = "${aws_cognito_resource_server.car_dashboard.identifier}/read"
  car_dashboard_write_scope = "${aws_cognito_resource_server.car_dashboard.identifier}/write"
}

resource "aws_cognito_resource_server" "car_dashboard" {
  identifier   = "car-dashboard"
  name         = "car-dashboard"
  user_pool_id = aws_cognito_user_pool.main.id

  scope {
    scope_name        = "read"
    scope_description = "ダッシュボード用の電池の時系列の読み取り"
  }

  scope {
    scope_name        = "write"
    scope_description = "家の外の端末に渡す文の書き込み（dashboard_share.tf）"
  }
}

resource "aws_cognito_user_pool_client" "car_dashboard" {
  name         = "${var.project}-car-dashboard"
  user_pool_id = aws_cognito_user_pool.main.id

  generate_secret                      = true
  allowed_oauth_flows                  = ["client_credentials"]
  allowed_oauth_scopes                 = [local.car_dashboard_scope, local.car_dashboard_write_scope]
  allowed_oauth_flows_user_pool_client = true

  token_validity_units {
    access_token = "hours"
  }
  access_token_validity = 24 # M2Mのトークンは発行のたびに課金されるので、上限まで延ばして使い回す
}

resource "aws_lambda_function" "car_dashboard" {
  function_name    = "${var.project}-car-dashboard"
  filename         = data.archive_file.car_mcp.output_path
  source_code_hash = data.archive_file.car_mcp.output_base64sha256
  runtime          = "python3.12"
  handler          = "dashboard.handler"
  role             = aws_iam_role.lambda_car_mcp.arn
  timeout          = 28 # car_mcpと同じく、API Gatewayの統合タイムアウト（30秒）より短くする
  memory_size      = 256

  environment {
    variables = merge(aws_lambda_function.car_mcp.environment[0].variables, {
      SHADOW_EVENTS_TABLE = aws_dynamodb_table.shadow_events.name
    })
  }
}

resource "aws_apigatewayv2_authorizer" "car_dashboard" {
  api_id           = aws_apigatewayv2_api.main.id
  authorizer_type  = "JWT"
  name             = "${var.project}-car-dashboard"
  identity_sources = ["$request.header.Authorization"]

  jwt_configuration {
    audience = [aws_cognito_user_pool_client.car_dashboard.id]
    issuer   = "https://cognito-idp.${var.aws_region}.amazonaws.com/${aws_cognito_user_pool.main.id}"
  }
}

resource "aws_apigatewayv2_integration" "car_dashboard" {
  api_id                 = aws_apigatewayv2_api.main.id
  integration_type       = "AWS_PROXY"
  integration_uri        = aws_lambda_function.car_dashboard.invoke_arn
  payload_format_version = "2.0"
  timeout_milliseconds   = 30000
}

resource "aws_apigatewayv2_route" "car_dashboard" {
  api_id               = aws_apigatewayv2_api.main.id
  route_key            = "GET /dashboard/battery"
  target               = "integrations/${aws_apigatewayv2_integration.car_dashboard.id}"
  authorizer_id        = aws_apigatewayv2_authorizer.car_dashboard.id
  authorization_type   = "JWT"
  authorization_scopes = [local.car_dashboard_scope]
}

resource "aws_lambda_permission" "apigw_car_dashboard" {
  statement_id  = "AllowAPIGWInvoke"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.car_dashboard.function_name
  principal     = "apigateway.amazonaws.com"
  source_arn    = "${aws_apigatewayv2_api.main.execution_arn}/*/*/dashboard/battery"
}
