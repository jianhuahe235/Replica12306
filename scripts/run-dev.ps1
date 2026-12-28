<#
规格依据：
- spec/01-scope-and-domain.md §2.1 SCP-001（后端 REST API + 最小网页）
- spec/09-api-and-web-spec.md §6.1（Spring Boot 托管静态网页）
- spec/10-concurrency-and-test-design.md §7.1（本地凭据不提交）

用途：从 .local/db.env 读取本地开发库凭据后启动应用，默认 http://127.0.0.1:8080/。
不会把密码写入日志；.local/ 已在 .gitignore 中忽略。
#>
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root ".local\db.env"

if (Test-Path -LiteralPath $envFile) {
    foreach ($line in Get-Content -Encoding UTF8 -LiteralPath $envFile) {
        if ($line -match "^([^=]+)=(.*)$") {
            $name = $Matches[1]
            if ($name -in @(
                "REPLICA_DB_URL", "REPLICA_DB_USERNAME", "REPLICA_DB_PASSWORD",
                "REPLICA_TEST_DB_URL", "REPLICA_TEST_DB_USERNAME", "REPLICA_TEST_DB_PASSWORD"
            )) {
                Set-Item -Path "Env:$name" -Value $Matches[2]
            }
        }
    }
}

Push-Location $root
try {
    & mvn -B spring-boot:run
    exit $LASTEXITCODE
} finally {
    Pop-Location
}

