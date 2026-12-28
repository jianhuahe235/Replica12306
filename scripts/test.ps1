<#
规格依据：
- spec/05-test-strategy.md §7（真实 MySQL 测试环境、Maven + JUnit 5）
- spec/10-concurrency-and-test-design.md §7.1（replica12306_test 专用测试库、不提交凭据）

用途：从 .local/db.env 读取本地测试凭据后执行 Maven 测试；不会打印密码。
用法：powershell -ExecutionPolicy Bypass -File scripts\test.ps1
      可选参数原样传给 Maven，例如 -Dtest=QueryIntegrationTest
#>
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$MavenArgs
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root ".local\db.env"

if (Test-Path -LiteralPath $envFile) {
    foreach ($line in Get-Content -Encoding UTF8 -LiteralPath $envFile) {
        if ($line -match "^([^=]+)=(.*)$") {
            $name = $Matches[1]
            # 只读取本地 env 文件中的已知键，不向终端输出值。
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
    & mvn -B test @MavenArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}

