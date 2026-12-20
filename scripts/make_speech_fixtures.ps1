# Synthetic Russian speech for the opt-in instrumented test. No microphone or network.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Speech
$output = Join-Path $PSScriptRoot '..\target\TEST_DATA_speech'
New-Item -ItemType Directory -Force -Path $output | Out-Null
$synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
try {
    $voice = $synth.GetInstalledVoices() | Where-Object {
        $_.Enabled -and $_.VoiceInfo.Culture.Name -eq 'ru-RU'
    } | Select-Object -First 1
    if (!$voice) { throw 'Install an offline ru-RU speech voice to generate the test files.' }
    $synth.SelectVoice($voice.VoiceInfo.Name)
    $format = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(
        16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,
        [System.Speech.AudioFormat.AudioChannel]::Mono)
    $amounts = @('десять','двадцать','тридцать','сорок','пятьдесят','шестьдесят','семьдесят','восемьдесят','девяносто','сто')
    for ($i = 0; $i -lt 20; $i++) {
        $recipient = if ($i -lt 10) { 'папе' } else { 'маме' }
        $verb = if ($i % 2) { 'Скинь' } else { 'Переведи' }
        $synth.Rate = ($i % 3) - 1
        $synth.SetOutputToWaveFile((Join-Path $output "$i.wav"), $format)
        $synth.Speak("$verb $recipient $($amounts[$i % 10]) тысяч сум")
        $synth.SetOutputToNull()
    }
    $enrollment = @('Я настраиваю проверку голоса', 'Покажи траты за эту неделю',
        'Сегодня хорошая погода', 'Сколько осталось на моей карте', 'Какие счета пора оплатить')
    $synth.Rate = 0
    for ($i = 0; $i -lt $enrollment.Count; $i++) {
        $synth.SetOutputToWaveFile((Join-Path $output "enroll$i.wav"), $format)
        $synth.Speak($enrollment[$i])
        $synth.SetOutputToNull()
    }
    Write-Output "Generated 20 test clips and 5 enrollment clips using $($voice.VoiceInfo.Name)"
} finally {
    $synth.Dispose()
}
