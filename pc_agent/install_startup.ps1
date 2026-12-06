# 로그인할 때 PC 에이전트를 창 없이 켠다. 지우려면: Remove-Item "$env:APPDATA\Microsoft\Windows\Start Menu\Programs\Startup\전장기록 PC 에이전트.lnk"
$py = (Get-Command pythonw -ErrorAction SilentlyContinue).Source
if (-not $py) { $py = Join-Path (Split-Path (Get-Command python).Source) 'pythonw.exe' }
$script = Join-Path $PSScriptRoot 'hs_bg_agent.py'
$lnk = Join-Path ([Environment]::GetFolderPath('Startup')) '전장기록 PC 에이전트.lnk'
$s = (New-Object -ComObject WScript.Shell).CreateShortcut($lnk)
$s.TargetPath = $py
$s.Arguments = "`"$script`""
$s.WorkingDirectory = $PSScriptRoot
$s.Save()
Write-Output "시작 프로그램에 등록했어요: $lnk"
Start-Process $py -ArgumentList "`"$script`"" -WorkingDirectory $PSScriptRoot -WindowStyle Hidden
Write-Output "지금 백그라운드로 켰어요. 로그: $env:LOCALAPPDATA\hs-bg-agent\agent.log"
