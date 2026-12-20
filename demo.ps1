# Walks through the wallet API against a running app. Safe to run many times:
# it registers two new users with random mobile numbers each time.
#
#   powershell -ExecutionPolicy Bypass -File demo.ps1

$ErrorActionPreference = 'Stop'
$api = 'http://localhost:8080/api'
$password = 'correct-horse-battery'
$agentNumber = if ($env:WALLET_AGENT_MOBILE_NUMBER) { $env:WALLET_AGENT_MOBILE_NUMBER } else { '+639170000001' }
$agentPassword = if ($env:WALLET_AGENT_PASSWORD) { $env:WALLET_AGENT_PASSWORD } else { 'local-agent-password' }

function Send-Request($method, $path, $token, $body, $key) {
    $headers = @{}
    if ($token) { $headers['Authorization'] = "Bearer $token" }
    if ($key) { $headers['Idempotency-Key'] = $key }
    $request = @{ Method = $method; Uri = "$api$path"; Headers = $headers }
    if ($body) {
        $request['Body'] = $body | ConvertTo-Json
        $request['ContentType'] = 'application/json'
    }
    Invoke-RestMethod @request
}

function Show-Refusal($action) {
    try {
        & $action | Out-Null
        Write-Host '   NOT REFUSED - this is a bug' -ForegroundColor Red
    }
    catch {
        if (-not $_.Exception.Response) { throw }
        Write-Host "   Refused with HTTP $([int]$_.Exception.Response.StatusCode)" -ForegroundColor Green
    }
}

function Get-Token($number, $secret) {
    (Send-Request POST '/login' $null @{ mobileNumber = $number; password = $secret }).accessToken
}

function New-Customer($name) {
    $number = '+639' + (Get-Random -Minimum 100000000 -Maximum 1000000000)
    Send-Request POST '/users' $null @{ mobileNumber = $number; fullName = $name; password = $password } | Out-Null
    $token = Get-Token $number $password
    $account = Send-Request POST '/accounts' $token
    Write-Host "   $name registered with $number"
    @{ Token = $token; Account = $account.id; Number = $number }
}

function Show-Balances {
    $anaBalance = (Send-Request GET "/accounts/$($ana.Account)" $ana.Token).balance
    $benBalance = (Send-Request GET "/accounts/$($ben.Account)" $ben.Token).balance
    Write-Host "   Ana: PHP $anaBalance   Ben: PHP $benBalance" -ForegroundColor Cyan
}

Write-Host '1. Ana and Ben register and open accounts'
$ana = New-Customer 'Ana Reyes'
$ben = New-Customer 'Ben Cruz'
Show-Balances

Write-Host '2. The agent cashes in PHP 500.00 for Ana'
$agent = Get-Token $agentNumber $agentPassword
Send-Request POST '/cash-ins' $agent @{ accountId = $ana.Account; amount = '500.00' } ([guid]::NewGuid()) | Out-Null
Show-Balances

Write-Host '3. Ana sends PHP 120.75 to Ben'
$payment = @{ fromAccountId = $ana.Account; toAccountId = $ben.Account; amount = '120.75' }
$key = [guid]::NewGuid()
$first = Send-Request POST '/transfers' $ana.Token $payment $key
Show-Balances

Write-Host '4. Ana loses signal and the phone retries with the same key'
$retry = Send-Request POST '/transfers' $ana.Token $payment $key
Write-Host "   Same transaction returned: $($first.transactionId -eq $retry.transactionId)"
Show-Balances

Write-Host '5. Ana tries to send more than she has'
$tooMuch = @{ fromAccountId = $ana.Account; toAccountId = $ben.Account; amount = '9999.00' }
Show-Refusal { Send-Request POST '/transfers' $ana.Token $tooMuch ([guid]::NewGuid()) }

Write-Host '6. Ben tries to spend from the account of Ana'
Show-Refusal { Send-Request POST '/transfers' $ben.Token $payment ([guid]::NewGuid()) }

Write-Host '7. Ana tries to cash in for herself'
Show-Refusal { Send-Request POST '/cash-ins' $ana.Token @{ accountId = $ana.Account; amount = '500.00' } ([guid]::NewGuid()) }
Show-Balances

Write-Host '8. The agent cashes in PHP 5000.00 by mistake, and takes it back'
$wrong = Send-Request POST '/cash-ins' $agent @{ accountId = $ana.Account; amount = '5000.00' } ([guid]::NewGuid())
Show-Balances
Send-Request POST "/cash-ins/$($wrong.transactionId)/reversal" $agent $null ([guid]::NewGuid()) | Out-Null
Show-Balances

Write-Host '9. Ana gets a code, and exchanges it for PHP 200.00 in cash'
$code = (Send-Request POST '/cash-out-codes' $ana.Token @{ accountId = $ana.Account; amount = '200.00' }).code
$cashOut = @{ mobileNumber = $ana.Number; code = $code }
Send-Request POST '/cash-outs' $agent $cashOut ([guid]::NewGuid()) | Out-Null
Show-Balances

Write-Host '10. Someone tries to use the same code again'
Show-Refusal { Send-Request POST '/cash-outs' $agent $cashOut ([guid]::NewGuid()) }

Write-Host '11. Ben asks Ana for PHP 50.00, and she pays'
$question = @{ accountId = $ben.Account; mobileNumber = $ana.Number; amount = '50.00'; note = 'Merienda' }
$request = Send-Request POST '/money-requests' $ben.Token $question ([guid]::NewGuid())
$answer = @{ fromAccountId = $ana.Account }
Send-Request POST "/money-requests/$($request.id)/payment" $ana.Token $answer ([guid]::NewGuid()) | Out-Null
Show-Balances

Write-Host '12. Ana tries to pay the same request again'
Show-Refusal { Send-Request POST "/money-requests/$($request.id)/payment" $ana.Token $answer ([guid]::NewGuid()) }

Write-Host '13. History of Ana, newest first'
(Send-Request GET "/accounts/$($ana.Account)/entries" $ana.Token).items |
    Format-Table type, amount, balanceAfter, createdAt -AutoSize

Write-Host '14. Cash drawer of the agent today'
Send-Request GET '/counter/today' $agent | Format-List
