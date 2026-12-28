import { useState } from "react";
import home from "./assets/home.png";
import chat from "./assets/chat.png";
import settings from "./assets/settings.png";
import bengali from "./assets/home_bn.png";
import schema from "../supabase/schema.sql?raw";

const shots = [
  { src: home, label: "Talk screen" },
  { src: chat, label: "Offline commands" },
  { src: bengali, label: "Bengali interface" },
  { src: settings, label: "Searchable settings" },
];

const features: [string, string][] = [
  ["Three languages", "Bengali, Hindi and English UI, commands and replies. Male or female voice, three speeds, wake word “Mira” or your own name."],
  ["Three moods + Live", "Agent, Chat and My Girlfriend modes. Gemini Live voice with captions and saved history."],
  ["Phone control", "Apps, torch, volume, alarms, navigation, screen tap and type, calls, message replies, Do Not Disturb, calendar drafts."],
  ["Files and OCR", "Offline PDF, Word, Excel, image and text search. Tesseract scan for Bengali, Hindi and English."],
  ["Daily tools", "To-dos, notes, expenses, flashcards, morning briefing and a home screen widget."],
  ["AI failover", "Gemini first, then Groq, OpenRouter, NVIDIA or your own connectors, with a one-hour cooldown."],
  ["Create", "Descriptions and hashtags, Metricool scheduling with confirmation, single or multi-speaker WAV voices."],
  ["Security", "Keystore-encrypted keys, voice lock, app lock, payment app shield, confirmations for risky actions."],
  ["Cloud", "Supabase sign-in, shared files with owner-only writes, strictly private notes through row level security."],
];

const caveats = [
  "Not tested on a physical phone. Mic, speech, Accessibility, calls, messages, Live, voice generation, OCR, Metricool and Supabase still need on-device checks with your accounts.",
  "Voice lock is a lightweight convenience check, not a secure biometric.",
  "The wake word uses the phone's speech recognizer, so some phones beep and battery use is higher.",
  "On Android 13+, a sideloaded APK needs “Allow restricted settings” before enabling Accessibility and Notification access.",
  "Not included: direct social uploads, GitHub and Pixalera connectors, phone control in Live, Translate and Favorites tabs, sherpa-onnx.",
];

function Code({ text }: { text: string }) {
  const [state, setState] = useState("Copy");
  const copy = () =>
    navigator.clipboard
      .writeText(text)
      .then(() => setState("Copied"))
      .catch(() => setState("Select and copy"));
  return (
    <div className="relative rounded-xl border border-white/10 bg-black/40">
      <button onClick={copy} className="absolute right-2 top-2 rounded-md bg-white/10 px-3 py-1 text-xs hover:bg-white/20">
        {state}
      </button>
      <pre className="max-h-80 overflow-auto p-4 pt-11 text-xs leading-relaxed text-violet-100">{text}</pre>
    </div>
  );
}

export default function App() {
  return (
    <div className="min-h-screen bg-[#0f0d1a] text-slate-200">
      <main className="mx-auto max-w-5xl space-y-14 px-5 py-12">
        <header>
          <p className="text-sm font-medium text-pink-300">Android app · Kotlin · minSdk 28 · targetSdk 35</p>
          <h1 className="mt-2 text-4xl font-bold text-white sm:text-5xl">Mira Agent</h1>
          <p className="mt-3 max-w-2xl text-lg text-slate-300">
            A voice assistant for Bengali, Hindi and English. This page describes the Android project in this repository;
            the app itself runs on your phone, not in the browser.
          </p>
          <p className="mt-4 inline-block rounded-lg bg-emerald-400/10 px-3 py-2 text-sm text-emerald-300">
            The debug APK builds, and unit and simulated-Android tests pass. Not yet run on a real device.
          </p>
        </header>

        <section aria-label="Screenshots">
          <div className="grid grid-cols-2 gap-4 md:grid-cols-4">
            {shots.map((s) => (
              <figure key={s.label}>
                <img src={s.src} alt={s.label} className="w-full rounded-2xl border border-white/10" />
                <figcaption className="mt-2 text-center text-xs text-slate-400">{s.label}</figcaption>
              </figure>
            ))}
          </div>
          <p className="mt-3 text-xs text-slate-500">Rendered from the app's code in a simulated Android environment.</p>
        </section>

        <section>
          <h2 className="mb-4 text-2xl font-semibold text-white">Features</h2>
          <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {features.map(([title, text]) => (
              <li key={title} className="rounded-xl bg-white/5 p-4">
                <h3 className="font-semibold text-violet-300">{title}</h3>
                <p className="mt-1 text-sm text-slate-300">{text}</p>
              </li>
            ))}
          </ul>
        </section>

        <section className="space-y-3">
          <h2 className="text-2xl font-semibold text-white">Build the APK</h2>
          <p className="text-sm">Needs JDK 17 and Android SDK 35, or open the folder in Android Studio. See README.md.</p>
          <Code text={"bash gradlew assembleDebug\n# output: app/build/outputs/apk/debug/app-debug.apk"} />
          <ol className="list-decimal space-y-1 pl-5 text-sm">
            <li>Install the APK and allow the microphone.</li>
            <li>Run Settings → Self check and fix any warnings.</li>
            <li>Add your Gemini API key under Settings → Connectors &amp; AI.</li>
          </ol>
        </section>

        <section className="space-y-3">
          <h2 className="text-2xl font-semibold text-white">Supabase SQL (optional)</h2>
          <p className="text-sm">Run once in the Supabase SQL editor. Use only the publishable (anon) key in the app.</p>
          <Code text={schema} />
        </section>

        <section>
          <h2 className="mb-3 text-2xl font-semibold text-white">Before you rely on it</h2>
          <ul className="list-disc space-y-2 pl-5 text-sm">
            {caveats.map((c) => (
              <li key={c}>{c}</li>
            ))}
          </ul>
        </section>
      </main>
    </div>
  );
}
