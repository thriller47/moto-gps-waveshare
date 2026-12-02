# Publish the already tested local bundle into main assets, without training or exporting.
# No Git commit or push here; the operator reviews the four staged paths separately.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $root
$branch = (git branch --show-current)
if ($LASTEXITCODE -ne 0 -or $branch -ne 'test/offline-nlu') { throw 'Expected branch test/offline-nlu.' }
$src = Join-Path $root 'platforms\android\app\src\debug\assets\motonlu'
$dst = Join-Path $root 'platforms\android\app\src\main\assets\motonlu'
$expected = @{
    'model.onnx' = '0f0b39d99a751ffeebaa9a96891ea051fdf5cf5b660549c519e3bd55115e7435'
    'vocab.json' = '84f8bfb7313d20587fa80fe7309d482aa9efda4d03bebfe95bedce6066fa732f'
    'fixtures.json' = 'fe5c87834c3d43e5cb6dee715ba357637e8fa645894dd1ca16c15cba1ac996b4'
}
$manifestKeys = @{ 'model.onnx'='model_sha256'; 'vocab.json'='vocab_sha256'; 'fixtures.json'='fixtures_sha256' }
$names = @('manifest.json','model.onnx','vocab.json','fixtures.json')
function Assert-Bundle([string]$path) {
    $manifest = Get-Content -Raw -Encoding UTF8 (Join-Path $path 'manifest.json') | ConvertFrom-Json
    if ($manifest.version -ne 1 -or $manifest.model -ne 'v7.2' -or
        $manifest.checkpoint_sha256 -ne '37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73' -or
        $manifest.model_bytes -ne 67995625 -or $manifest.fixture_count -ne 32) {
        throw 'Unexpected manifest. Do not publish a different model.'
    }
    foreach ($name in $expected.Keys) {
        $file = Join-Path $path $name
        if ((Get-FileHash -Algorithm SHA256 $file).Hash.ToLowerInvariant() -ne $expected[$name] -or
            $manifest.($manifestKeys[$name]) -ne $expected[$name]) {
            throw "SHA-256 mismatch: $file"
        }
    }
    if ((Get-Item (Join-Path $path 'model.onnx')).Length -ne 67995625) { throw 'Wrong model size.' }
}
if (-not (Test-Path -LiteralPath (Join-Path $dst 'LICENSE.txt') -PathType Leaf)) { throw 'Pull the distribution preparation commit first.' }
if (Test-Path -LiteralPath (Join-Path $src 'manifest.json')) {
    Assert-Bundle $src
    foreach ($name in $names) {
        $from = Join-Path $src $name
        $to = Join-Path $dst $name
        if (Test-Path -LiteralPath $to) {
            if ((Get-FileHash $from).Hash -ne (Get-FileHash $to).Hash) { throw "Different existing destination: $to" }
        } else {
            Copy-Item -LiteralPath $from -Destination $to
        }
    }
    Assert-Bundle $dst
    # Delete the duplicate debug files only after all four have been copied and verified.
    foreach ($name in $names) { Remove-Item -LiteralPath (Join-Path $src $name) }
} else {
    Assert-Bundle $dst
}
foreach ($name in $names) {
    git add -- "platforms/android/app/src/main/assets/motonlu/$name"
    if ($LASTEXITCODE -ne 0) { throw "git add failed: $name" }
    $path = "platforms/android/app/src/main/assets/motonlu/$name"
    $rawBlob = git hash-object --no-filters -- $path
    if ($LASTEXITCODE -ne 0) { throw "git hash-object failed: $name" }
    $stagedBlob = git rev-parse --verify (":" + $path)
    if ($LASTEXITCODE -ne 0 -or $rawBlob -ne $stagedBlob) {
        throw "Staged bytes differ from the verified file: $name"
    }
}
git diff --cached --stat
if ($LASTEXITCODE -ne 0) { throw 'git diff failed.' }
Write-Host 'PASS: frozen V7.2 bundle staged. Review the four files before committing.'
