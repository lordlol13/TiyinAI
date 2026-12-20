import test from 'node:test';
import assert from 'node:assert/strict';
import {
  sampleSimulatedSpeechFrame,
  VOICE_HALO_BIN_COUNT,
  type VoiceAudioFrame,
} from './voiceInputMonitor.ts';

function makeFrame(): VoiceAudioFrame {
  return {
    amplitude: 0,
    low: 0,
    mid: 0,
    high: 0,
    bins: new Float32Array(VOICE_HALO_BIN_COUNT),
    isPeak: false,
  };
}

test('sampleSimulatedSpeechFrame stays in quiet band for quiet mode', () => {
  assert.equal(VOICE_HALO_BIN_COUNT, 48);
  const frame = makeFrame();
  for (let t = 0; t <= 5; t += 0.25) {
    sampleSimulatedSpeechFrame(t, 'quiet', frame);
    assert.ok(frame.amplitude >= 0.11 && frame.amplitude <= 0.241, `amp=${frame.amplitude}`);
    assert.ok(frame.low >= 0 && frame.low <= 1);
    assert.ok(frame.mid >= 0 && frame.mid <= 1);
    assert.ok(frame.high >= 0 && frame.high <= 1);
    assert.ok(Math.abs(frame.bins[0] - frame.amplitude) < 1e-6);
    assert.ok(Math.abs(frame.bins[47] - frame.amplitude) < 1e-6);
  }
});

test('sampleSimulatedSpeechFrame stays in loud band for loud mode', () => {
  const frame = makeFrame();
  for (let t = 0; t <= 5; t += 0.25) {
    sampleSimulatedSpeechFrame(t, 'loud', frame);
    assert.ok(frame.amplitude >= 0.62 && frame.amplitude <= 0.98, `amp=${frame.amplitude}`);
    assert.ok(frame.low >= 0.58 && frame.low <= 1);
    assert.ok(frame.mid >= 0.56 && frame.mid <= 1);
    assert.ok(frame.high >= 0.42 && frame.high <= 1);
  }
});

test('sampleSimulatedSpeechFrame clamps auto mode within [0.09, 0.95]', () => {
  const frame = makeFrame();
  for (let t = 0; t <= 10; t += 0.2) {
    sampleSimulatedSpeechFrame(t, 'auto', frame);
    assert.ok(frame.amplitude >= 0.09 && frame.amplitude <= 0.95, `amp=${frame.amplitude}`);
    assert.ok(frame.low >= 0.08 && frame.low <= 1);
    assert.ok(frame.mid >= 0.07 && frame.mid <= 1);
    assert.ok(frame.high >= 0.05 && frame.high <= 1);
  }
});
