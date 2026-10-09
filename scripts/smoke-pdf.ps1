#requires -Version 7.4
# 冒烟脚本共用：点源引入（. "$PSScriptRoot\smoke-pdf.ps1"）后调用 New-SmokePdf。

# 生成单页文本 PDF：按字节计算 xref 偏移，PDFBox 可直接解析。
function New-SmokePdf([string]$Path, [string[]]$Lines) {
    $text = ($Lines | ForEach-Object { "($($_ -replace '([\\()])', '\$1')) Tj T*" }) -join "`n"
    $stream = "BT /F1 11 Tf 14 TL 50 780 Td`n$text`nET"
    $objects = @(
        '<< /Type /Catalog /Pages 2 0 R >>',
        '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
        '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>',
        '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
        "<< /Length $($stream.Length) >>`nstream`n$stream`nendstream"
    )
    $builder = [Text.StringBuilder]::new("%PDF-1.4`n")
    $offsets = foreach ($i in 0..($objects.Count - 1)) {
        $builder.Length
        [void]$builder.Append("$($i + 1) 0 obj`n$($objects[$i])`nendobj`n")
    }
    $xref = $builder.Length
    [void]$builder.Append("xref`n0 $($objects.Count + 1)`n0000000000 65535 f `n")
    foreach ($offset in $offsets) { [void]$builder.Append(('{0:D10} 00000 n `n' -f $offset)) }
    [void]$builder.Append("trailer`n<< /Size $($objects.Count + 1) /Root 1 0 R >>`nstartxref`n$xref`n%%EOF`n")
    [IO.File]::WriteAllText($Path, $builder.ToString(), [Text.Encoding]::ASCII)
}
