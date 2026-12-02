package ru.pechenkanow.emeraldbuddy;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;

/** Микрофон: выбор устройства, усиление, всегда отдаёт 16 кГц моно. */
public final class AudioCapture implements AutoCloseable {
	public static final int RATE = 16000;

	private final TargetDataLine line;
	/** Во сколько раз уменьшать частоту (если микрофон не умеет 16 кГц, открываем 48 кГц и делим на 3). */
	private final int decimate;
	private final float gain;
	private volatile float level;

	private AudioCapture(TargetDataLine line, int decimate, float gain) {
		this.line = line;
		this.decimate = decimate;
		this.gain = gain;
	}

	/** Список микрофонов. */
	public static List<String> devices() {
		List<String> out = new ArrayList<>();
		Line.Info info = new Line.Info(TargetDataLine.class);
		for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
			try {
				Mixer m = AudioSystem.getMixer(mi);
				if (m.isLineSupported(info)) out.add(mi.getName());
			} catch (Exception ignored) {}
		}
		return out;
	}

	public static AudioCapture open() throws Exception {
		PetConfig c = PetConfig.get();
		float gain = Math.max(0.2f, Math.min(8f, c.micGain));
		for (int rate : new int[]{RATE, 48000, 44100}) {
			AudioFormat fmt = new AudioFormat(rate, 16, 1, true, false);
			try {
				TargetDataLine line = openLine(c.micDevice, fmt);
				line.open(fmt, rate / 5 * 2); // буфер ~200 мс
				line.start();
				int dec = rate == RATE ? 1 : rate == 48000 ? 3 : 0;
				if (dec == 0) {
					// 44.1 кГц → упрощённо берём почти каждый 3-й (≈14.7 кГц достаточно для речи)
					dec = 3;
				}
				return new AudioCapture(line, dec, gain);
			} catch (Exception e) {
				// пробуем следующую частоту
			}
		}
		throw new RuntimeException("микрофон не открывается. Проверь, что он подключён и разрешён в Параметры → Конфиденциальность → Микрофон");
	}

	private static TargetDataLine openLine(String deviceName, AudioFormat fmt) throws Exception {
		DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
		if (deviceName != null && !deviceName.isBlank()) {
			for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
				if (mi.getName().equals(deviceName) || mi.getName().toLowerCase().contains(deviceName.toLowerCase())) {
					Mixer m = AudioSystem.getMixer(mi);
					if (m.isLineSupported(info)) return (TargetDataLine) m.getLine(info);
				}
			}
		}
		return (TargetDataLine) AudioSystem.getLine(info);
	}

	/**
	 * Читает кусок звука (~20 мс) и возвращает отсчёты 16 кГц с усилением.
	 */
	public short[] read() {
		int frames = 320 * decimate;
		byte[] buf = new byte[frames * 2];
		int n = line.read(buf, 0, buf.length);
		int count = n / 2 / decimate;
		short[] out = new short[count];
		double sum = 0;
		for (int i = 0; i < count; i++) {
			int acc = 0;
			for (int k = 0; k < decimate; k++) {
				int j = (i * decimate + k) * 2;
				acc += (short) ((buf[j] & 0xFF) | (buf[j + 1] << 8));
			}
			float v = acc / (float) decimate * gain;
			int s = (int) Math.max(-32768, Math.min(32767, v));
			out[i] = (short) s;
			sum += (double) s * s;
		}
		level = count == 0 ? 0 : (float) Math.sqrt(sum / count) / 32768f;
		return out;
	}

	/** Громкость последнего куска, 0..1. */
	public float level() {
		return level;
	}

	@Override
	public void close() {
		line.stop();
		line.close();
	}

	/** Громкость (RMS) массива, 0..1. */
	public static float rms(short[] s) {
		if (s.length == 0) return 0;
		double sum = 0;
		for (short v : s) sum += (double) v * v;
		return (float) Math.sqrt(sum / s.length) / 32768f;
	}

	/** Нормализует громкость фразы (тихий голос распознаётся гораздо хуже). */
	public static short[] normalize(short[] s) {
		int peak = 1;
		for (short v : s) peak = Math.max(peak, Math.abs(v));
		float k = Math.min(8f, 29000f / peak);
		short[] out = new short[s.length];
		for (int i = 0; i < s.length; i++) out[i] = (short) Math.max(-32768, Math.min(32767, s[i] * k));
		return out;
	}
}
