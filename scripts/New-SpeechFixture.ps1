# Windows PowerShell, System.Speech e uma voz local pt-BR.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Speech
$synth = [System.Speech.Synthesis.SpeechSynthesizer]::new()
$audio = [IO.MemoryStream]::new()
try {
    $voice = $synth.GetInstalledVoices() |
        Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.Name -eq 'pt-BR' } |
        Sort-Object { $_.VoiceInfo.Name } | Select-Object -First 1
    if (!$voice) { throw 'A geração exige uma voz pt-BR instalada localmente.' }
    $synth.SelectVoice($voice.VoiceInfo.Name)
    $synth.Rate = -1
    $synth.Volume = 100
    $format = [System.Speech.AudioFormat.SpeechAudioFormatInfo]::new(16000, 'Sixteen', 'Mono')
    $synth.SetOutputToAudioStream($audio, $format)
    $synth.Speak('Eu guardei os meus óculos na gaveta. Os óculos estão na gaveta.')
    $synth.SetOutputToNull()
    $pcm = $audio.ToArray()
    if ($pcm.Length -lt 32000 -or $pcm.Length % 2) { throw 'PCM incompleto.' }
    $folder = Join-Path $PSScriptRoot '../app/build/generated/speech-fixture'
    [IO.Directory]::CreateDirectory($folder) | Out-Null
    $asset = Join-Path $folder 'oculos.pcm'
    [IO.File]::WriteAllBytes($asset, $pcm)
} finally {
    $synth.Dispose()
    $audio.Dispose()
}
