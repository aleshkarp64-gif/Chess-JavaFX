param(
    [string]$OutputDirectory = 'dist',
    [string]$Repository = "$HOME\.m2\repository",
    [switch]$Offline
)

# Build from a fresh source snapshot. Never package an old target or the user's database.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not [IO.Path]::IsPathRooted($OutputDirectory)) {
    $OutputDirectory = Join-Path $root $OutputDirectory
}
if (Test-Path -LiteralPath $OutputDirectory) {
    throw "Output directory already exists. Specify a new -OutputDirectory. $OutputDirectory"
}
$jdk = $env:JAVA_HOME
if (-not $jdk) {
    $settings = & { $ErrorActionPreference = 'Continue'; java.exe -XshowSettings:properties -version 2>&1 }
    $jdk = ($settings | Select-String '^\s*java\.home = ' | Select-Object -First 1).ToString().Split('=',2)[1].Trim()
}
if (!(Test-Path -LiteralPath "$jdk\bin\jpackage.exe") -or
        !(Select-String -LiteralPath "$jdk\release" -Pattern '^OS_ARCH="(x86_64|amd64)"$' -Quiet)) {
    throw 'Set JAVA_HOME to a Windows x64 JDK with jpackage.'
}

$build = New-Item -ItemType Directory -Path (Join-Path $root ("target\windows-" + [guid]::NewGuid().ToString('N').Substring(0,8)))
$source = New-Item -ItemType Directory -Path "$build\source"
foreach ($name in @('src','pom.xml','README.md','mvnw.cmd','.mvn','packaging')) {
    Copy-Item -LiteralPath (Join-Path $root $name) -Destination $source.FullName -Recurse
}
[xml]$pom = Get-Content -LiteralPath "$source\pom.xml" -Encoding UTF8 -Raw
$fx = $pom.project.properties.'javafx.version'
$bc = $pom.project.properties.'bouncycastle.version'
$sqlite = ($pom.project.dependencies.dependency | Where-Object artifactId -eq 'sqlite-jdbc').version

Push-Location -LiteralPath $source.FullName
try {
    $options = @('test', '-Dtest=*Test,GameViewIT', "-Dmaven.repo.local=$Repository")
    if ($Offline) { $options += '-o' }
    & .\mvnw.cmd @options
    if ($LASTEXITCODE) { throw 'Maven tests failed.' }
} finally {
    Pop-Location
}

$inputDir = New-Item -ItemType Directory -Path "$build\input"
& "$jdk\bin\jar.exe" --create --file "$inputDir\chess.jar" -C "$source\target\classes" .
if ($LASTEXITCODE) { throw 'Cannot create chess.jar.' }
$driver = "$Repository\org\xerial\sqlite-jdbc\$sqlite\sqlite-jdbc-$sqlite.jar"
Copy-Item -LiteralPath $driver -Destination $inputDir.FullName
foreach ($part in @('bcpkix','bcutil','bcprov')) {
    $artifact = "$part-jdk18on"
    Copy-Item -LiteralPath "$Repository\org\bouncycastle\$artifact\$bc\$artifact-$bc.jar" -Destination $inputDir.FullName
}

# jpackage builds a portable folder with a native launcher and a private JVM.
# Put JavaFX on the module path only, outside the launcher classpath.
$packageOptions = @(
    '--type', 'app-image', '--name', 'Chess', '--app-version', $pom.project.version,
    '--dest', $build.FullName, '--input', $inputDir.FullName,
    '--main-jar', 'chess.jar', '--main-class', 'chess.ui.ChessApp',
    '--add-modules', 'java.desktop,java.sql.rowset,jdk.unsupported,jdk.localedata,java.management,java.naming,jdk.crypto.ec',
    '--jlink-options', '--no-header-files --no-man-pages --strip-debug --strip-native-commands --include-locales=en,ru',
    '--java-options', '--module-path=$APPDIR/fx',
    '--java-options', '--add-modules=javafx.controls',
    '--java-options', '--enable-native-access=javafx.graphics,ALL-UNNAMED',
    '--java-options', '-Djava.library.path=$APPDIR/fx',
    '--java-options', '-Dorg.sqlite.lib.path=$APPDIR/native'
)
& "$jdk\bin\jpackage.exe" @packageOptions
if ($LASTEXITCODE) { throw 'Cannot build the Windows application.' }
$chess = Get-Item "$build\Chess"
$modules = New-Item -ItemType Directory -Path "$chess\app\fx"
foreach ($part in @('base','graphics','controls')) {
    Copy-Item -LiteralPath "$Repository\org\openjfx\javafx-$part\$fx\javafx-$part-$fx-win.jar" -Destination $modules.FullName
}

# Load shipped native libraries even on a first run without writable caches.
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Copy-JarEntries([string]$jarFile, [string]$filter, [string]$destination) {
    $archive = [IO.Compression.ZipFile]::OpenRead($jarFile)
    try {
        $matchesFound = @($archive.Entries | Where-Object { $_.FullName -match $filter })
        if (!$matchesFound.Count) { throw "Missing $filter in $jarFile" }
        foreach ($entry in $matchesFound) {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $destination $entry.Name))
        }
    } finally {
        $archive.Dispose()
    }
}
$native = New-Item -ItemType Directory -Path "$chess\app\native"
Copy-JarEntries "$modules\javafx-graphics-$fx-win.jar" '^[^/]+\.dll$' $modules.FullName
Copy-JarEntries $driver '^org/sqlite/native/Windows/x86_64/sqlitejdbc\.dll$' $native.FullName
Copy-JarEntries $driver '/LICENSE(\.zentus)?$' $native.FullName
foreach ($name in @('LICENSE','README')) {
    if (Test-Path -LiteralPath "$jdk\$name") {
        Copy-Item -LiteralPath "$jdk\$name" -Destination "$chess\runtime"
    }
}
Copy-Item -LiteralPath "$source\packaging\README.txt","$source\src\main\resources\db\schema.sql" -Destination $chess.FullName
Copy-Item -LiteralPath "$source\src\main\resources\db\club.sql" -Destination $chess.FullName
$sources = New-Item -ItemType Directory -Path "$chess\source"
foreach ($name in @('src','pom.xml','README.md','mvnw.cmd','.mvn','packaging')) {
    Copy-Item -LiteralPath (Join-Path $source $name) -Destination $sources.FullName -Recurse
}


$output = New-Item -ItemType Directory -Path $OutputDirectory
$zip = Join-Path $output.FullName 'Chess-Windows-x64.zip'
Copy-Item -LiteralPath $chess.FullName -Destination $output.FullName -Recurse
[IO.Compression.ZipFile]::CreateFromDirectory("$output\Chess", $zip, [IO.Compression.CompressionLevel]::Optimal, $true)
$hash = (Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant()
Set-Content -LiteralPath "$zip.sha256" -Value "$hash  Chess-Windows-x64.zip" -Encoding ASCII
Write-Output "Archive: $zip"
Write-Output "SHA256: $hash"

