param(
  [switch]$ToStockReady,
  [string]$Phone = "13333333333",
  [string]$ProductId = "896e58b6d4c045e193ca31fbcfc5c5d2",
  [string]$Base = "http://127.0.0.1:8000"
)

$ErrorActionPreference = "Stop"
# 让控制台按 UTF-8 显示中文（Windows PowerShell 5.1 默认 GBK，接口返回的中文会变乱码）
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$OutputEncoding = [System.Text.Encoding]::UTF8

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

# 把 JSON 写成临时文件再交给 curl，避免 PowerShell 5.1 把参数里的双引号吃掉
function New-JsonFile($obj) {
  $p = Join-Path $env:TEMP ("shop-body-" + [guid]::NewGuid().ToString() + ".json")
  [System.IO.File]::WriteAllText($p, ($obj | ConvertTo-Json -Compress -Depth 6), $utf8NoBom)
  return $p
}

function Invoke-Json([string]$method, [string]$url, $body, [string]$token, [string[]]$extra) {
  $curlArgs = @("-s", "-X", $method, $url)
  if ($token) { $curlArgs += @("-H", "Authorization: Bearer $token") }
  if ($extra) { $curlArgs += $extra }
  if ($body) {
    $f = New-JsonFile $body
    $curlArgs += @("-H", "Content-Type: application/json; charset=utf-8", "--data-binary", "@$f")
  }
  $raw = & curl.exe @curlArgs
  if (-not $raw) { throw "接口无响应: $method $url" }
  return $raw | ConvertFrom-Json
}

# 0) 后端是否在线
try {
  Invoke-RestMethod -Uri "$Base/api/categories" -TimeoutSec 5 | Out-Null
} catch {
  Write-Output "后端没启动。请先在项目根目录执行： java -jar backend-java\target\shop-backend-1.0.0.jar"
  exit 1
}

# 卖家 token
$sellerToken = (Invoke-Json "POST" "$Base/api/seller/login" @{ username = "seller"; password = "seller123" }).token
if (-not $sellerToken) { throw "卖家登录失败，请确认账号 seller / seller123" }

# 1) 挑一件在售商品（默认用指定的 $ProductId，下架了就自动换第一件在售非定制商品）
function Get-UsableProduct([string]$preferId) {
  $resp = (curl.exe -s "$Base/api/products?page=1&page_size=100") | ConvertFrom-Json
  if ($resp.error) { throw ("读取商品列表失败: " + $resp.error.message) }
  $list = $resp.items
  if ($preferId) {
    $hit = $list | Where-Object { $_.id -eq $preferId } | Select-Object -First 1
    if ($hit -and $hit.status -eq "ON_SALE" -and $hit.available_stock -gt 0) { return $hit }
  }
  $fallback = $list | Where-Object { $_.status -eq "ON_SALE" -and $_.available_stock -gt 0 -and -not $_.is_custom } | Select-Object -First 1
  if (-not $fallback) { $fallback = $list | Where-Object { $_.status -eq "ON_SALE" -and $_.available_stock -gt 0 } | Select-Object -First 1 }
  return $fallback
}

$product = Get-UsableProduct $ProductId
if (-not $product) { throw "没有可用的在售商品，请先在卖家后台把一件商品上架并留出库存" }
if ($product.id -ne $ProductId) {
  Write-Output ("提示: 指定商品不可用（已下架或无库存），已自动换成: " + $product.name + " (" + $product.id + ")")
}
$ProductId = $product.id

# 建结算会话（刻意不带 shipping_address）
$buyer = @{ phone = $Phone; name = "verify" }
$agentHeaders = @("-H", "Authorization: Bearer acp-demo-token-2026", "-H", "API-Version: 2026-11-19", "-H", ("Idempotency-Key: " + [guid]::NewGuid().ToString()))
$session = Invoke-Json "POST" "$Base/checkout_sessions" @{
  buyer      = $buyer
  currency   = "CNY"
  line_items = @(@{ id = $ProductId; quantity = 1 })
} $null $agentHeaders
if (-not $session.id) { throw ("建会话失败: " + ($session | ConvertTo-Json -Depth 8)) }
Write-Output ("结算会话: " + $session.id)

# 2) 完成下单 → 无地址订单
$completeHeaders = @("-H", "Authorization: Bearer acp-demo-token-2026", "-H", "API-Version: 2026-11-19", "-H", ("Idempotency-Key: " + [guid]::NewGuid().ToString()))
$done = Invoke-Json "POST" "$Base/checkout_sessions/$($session.id)/complete" @{ buyer = $buyer } $null $completeHeaders
if (-not $done.order) { throw ("下单失败: " + ($done | ConvertTo-Json -Depth 8)) }
$orderId = $done.order.id

$detail = (Invoke-Json "GET" "$Base/api/seller/orders/$orderId" $null $sellerToken).order
Write-Output ("订单号: " + $detail.order_no + "  状态: " + $detail.status_label + "  有有效地址: " + [bool]$detail.hasAddress)

if ($ToStockReady) {
  # 3) 买家支付（走接口，绕过页面上的地址拦截）
  $sms = Invoke-Json "POST" "$Base/api/customer/sms-code" @{ phone = $Phone }
  $login = Invoke-Json "POST" "$Base/api/customer/phone-login" @{ phone = $Phone; code = $sms.code }
  $pay = Invoke-Json "POST" "$Base/api/customer/orders/$orderId/pay" @{ payment_method = "ALIPAY"; simulate_result = "SUCCESS" } $login.token
  Write-Output ("支付后状态: " + $pay.order.status_label)

  # 4) 卖家推进两次 → 备货完成
  foreach ($i in 1, 2) {
    $adv = Invoke-Json "POST" "$Base/api/seller/orders/$orderId/advance" $null $sellerToken
    Write-Output ("推进 $i : " + $adv.order.status_label)
  }
}

Write-Output ""
Write-Output "买家查看: http://localhost:5173/my/orders/$orderId"
Write-Output "卖家查看: http://localhost:5173/seller/orders/$orderId"



