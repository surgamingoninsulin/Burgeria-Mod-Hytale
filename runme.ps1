Set-Location 'I:\Projects\Hytale\Burgeria-Mod-Hytale'   # replace with your actual mod folder

Get-ChildItem build\generated, src\main\resources -Recurse -File -ErrorAction SilentlyContinue |
    Select-Object FullName, Length | Format-Table -AutoSize

Get-ChildItem -Directory -Recurse -Depth 3 -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -in 'common','server','Common','Server','burgeria' } |
    Select-Object FullName
	
$moves = @(
    @{ From = 'build\generated\Common';   To = 'src\main\resources\Common' },
    @{ From = 'build\generated\Server';   To = 'src\main\resources\Server' },
    @{ From = 'build\generated\burgeria'; To = 'src\main\resources\burgeria' }
)

foreach ($m in $moves) {
    if (-not (Test-Path $m.From)) { continue }
    $srcRoot = (Resolve-Path $m.From).Path

    Get-ChildItem -Path $srcRoot -Recurse -File | ForEach-Object {
        $rel = $_.FullName.Substring($srcRoot.Length).TrimStart('\')
        $dst = Join-Path $m.To $rel
        $dstDir = Split-Path $dst -Parent
        if (-not (Test-Path $dstDir)) {
            New-Item -ItemType Directory -Path $dstDir -Force | Out-Null
        }
        Move-Item -Path $_.FullName -Destination $dst -Force
    }

    # Remove empty folders left behind in build\generated
    Remove-Item -Path $srcRoot -Recurse -Force
}
	
pause