# ─── dashboard_share（家の外にいる電子ペーパー端末へ、ダッシュボードの文を渡す） ─────
# 家のサーバーが PUT /dashboard/latest で置き、端末が GET /dashboard/latest で読む。
# 書く側は car_dashboard.tf のクライアントに足したスコープ car-dashboard/write、
# 読む側は家のサーバーが端末に渡した合言葉（コード側で SHA-256 を比べる）。
# そのため GET のルートには Authorizer を付けない。

data "archive_file" "dashboard_share" {
  type        = "zip"
  source_dir  = "${path.module}/lambda_src/dashboard_share"
  output_path = "${local.build_dir}/dashboard_share.zip"
  excludes    = ["tests"]
}

resource "aws_iam_role" "lambda_dashboard_share" {
  name               = "${var.project}-lambda-dashboard-share"
  assume_role_policy = data.aws_iam_policy_document.lambda_assume.json
}

resource "aws_iam_role_policy" "lambda_dashboard_share" {
  role = aws_iam_role.lambda_dashboard_share.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["logs:CreateLogGroup", "logs:CreateLogStream", "logs:PutLogEvents"]
        Resource = "arn:aws:logs:*:*:*"
      },
      {
        Effect   = "Allow"
        Action   = ["s3:GetObject", "s3:PutObject"]
        Resource = "${aws_s3_bucket.main.arn}/dashboard/latest.txt"
      },
    ]
  })
}

resource "aws_lambda_function" "dashboard_share" {
  function_name    = "${var.project}-dashboard-share"
  filename         = data.archive_file.dashboard_share.output_path
  source_code_hash = data.archive_file.dashboard_share.output_base64sha256
  runtime          = "python3.12"
  handler          = "index.handler"
  role             = aws_iam_role.lambda_dashboard_share.arn
  timeout          = 10
  memory_size      = 256

  environment {
    variables = {
      S3_BUCKET = aws_s3_bucket.main.bucket
    }
  }
}

resource "aws_apigatewayv2_integration" "dashboard_share" {
  api_id                 = aws_apigatewayv2_api.main.id
  integration_type       = "AWS_PROXY"
  integration_uri        = aws_lambda_function.dashboard_share.invoke_arn
  payload_format_version = "2.0"
}

resource "aws_apigatewayv2_route" "dashboard_share_put" {
  api_id               = aws_apigatewayv2_api.main.id
  route_key            = "PUT /dashboard/latest"
  target               = "integrations/${aws_apigatewayv2_integration.dashboard_share.id}"
  authorizer_id        = aws_apigatewayv2_authorizer.car_dashboard.id
  authorization_type   = "JWT"
  authorization_scopes = [local.car_dashboard_write_scope]
}

resource "aws_apigatewayv2_route" "dashboard_share_get" {
  api_id    = aws_apigatewayv2_api.main.id
  route_key = "GET /dashboard/latest"
  target    = "integrations/${aws_apigatewayv2_integration.dashboard_share.id}"
}

resource "aws_lambda_permission" "apigw_dashboard_share" {
  statement_id  = "AllowAPIGWInvoke"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.dashboard_share.function_name
  principal     = "apigateway.amazonaws.com"
  source_arn    = "${aws_apigatewayv2_api.main.execution_arn}/*/*/dashboard/latest"
}
