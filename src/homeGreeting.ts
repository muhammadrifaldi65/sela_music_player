import type { Locale } from "./translations";

type TimeSlot = "morning" | "midday" | "afternoon" | "evening" | "night";

interface GreetingEntry {
  title: string;
  subtitle: string;
}

const GREETINGS_ID: Record<TimeSlot, GreetingEntry[]> = {
  morning: [
    {
      title: "Halo {name}, apa yang mau kamu dengarkan pagi ini?",
      subtitle: "Awali pagimu dengan musik pilihan langsung dari akun YouTube Music-mu.",
    },
    {
      title: "Selamat pagi, {name}!",
      subtitle: "Lagu-lagu segar sudah siap menemani langkah pagimu hari ini.",
    },
    {
      title: "Pagi yang cerah, {name}",
      subtitle: "Yuk nyalakan semangat pagi dengan irama dan artis favoritmu.",
    },
  ],
  midday: [
    {
      title: "Halo {name}, mau putar lagu apa siang ini?",
      subtitle: "Tetap fokus dan bersemangat dengan rekomendasi yang pas untukmu.",
    },
    {
      title: "Selamat siang, {name}!",
      subtitle: "Bikin siangmu makin asyik bareng daftar putar dan lagu kesukaanmu.",
    },
    {
      title: "Lagi cari mood siang ini, {name}?",
      subtitle: "Pilihan musik dari YouTube Music-mu siap menemani aktivitasmu.",
    },
  ],
  afternoon: [
    {
      title: "Selamat sore, {name}",
      subtitle: "Saatnya melepas penat dengan alunan lagu yang sesuai seleramu.",
    },
    {
      title: "Halo {name}, mau santai sore bareng musik apa?",
      subtitle: "Nikmati suasana senja bersama lagu-lagu pilihan terbaikmu.",
    },
    {
      title: "Waktunya rehat sore, {name}",
      subtitle: "Irama hangat dari koleksi YouTube Music-mu sudah menanti.",
    },
  ],
  evening: [
    {
      title: "Selamat malam, {name}",
      subtitle: "Alunan santai dan lagu favoritmu sudah siap menemani malam ini.",
    },
    {
      title: "Halo {name}, apa yang mau kamu dengarkan malam ini?",
      subtitle: "Bersantai sejenak dengan pilihan musik khusus dari akunmu.",
    },
    {
      title: "Malam yang tenang, {name}",
      subtitle: "Putar lagu-lagu andalanmu untuk menutup hari dengan nyaman.",
    },
  ],
  night: [
    {
      title: "Masih terjaga, {name}?",
      subtitle: "Musik lembut dan lagu kesukaanmu siap menemani larut malam.",
    },
    {
      title: "Halo {name}, butuh teman musik dini hari ini?",
      subtitle: "Biar suasana tengah malam terasa lebih hangat lewat lagumu.",
    },
    {
      title: "Temani larut malammu, {name}",
      subtitle: "Pilihan tenang dari akun YouTube Music-mu sudah siap diputar.",
    },
  ],
};

const GREETINGS_EN: Record<TimeSlot, GreetingEntry[]> = {
  morning: [
    {
      title: "Hello {name}, what would you like to listen to this morning?",
      subtitle: "Start your morning right with picks straight from your YouTube Music.",
    },
    {
      title: "Good morning, {name}!",
      subtitle: "Fresh tracks and your favorite artists are ready to kick off the day.",
    },
    {
      title: "Bright morning vibes, {name}",
      subtitle: "Set the tone for your morning with songs tailored to your taste.",
    },
  ],
  midday: [
    {
      title: "Hey {name}, what's the soundtrack this afternoon?",
      subtitle: "Stay in the groove with personalized picks from your YouTube Music.",
    },
    {
      title: "Good afternoon, {name}!",
      subtitle: "Queue up your favorites to keep your midday energy flowing.",
    },
    {
      title: "Looking for a midday vibe, {name}?",
      subtitle: "Handpicked tracks from your listening habits are ready to play.",
    },
  ],
  afternoon: [
    {
      title: "Good late afternoon, {name}",
      subtitle: "Unwind as the day slows down with songs curated just for you.",
    },
    {
      title: "Hello {name}, what's playing this afternoon?",
      subtitle: "Golden hour tracks and personal favorites ready whenever you are.",
    },
    {
      title: "Time to ease into the evening, {name}",
      subtitle: "Relax with warm picks straight from your YouTube Music account.",
    },
  ],
  evening: [
    {
      title: "Good evening, {name}",
      subtitle: "Sit back and enjoy personalized music from your YouTube Music.",
    },
    {
      title: "Hello {name}, what would you like to hear tonight?",
      subtitle: "Your evening mix and favorite songs are lined up and ready.",
    },
    {
      title: "Time to unwind tonight, {name}",
      subtitle: "Close out the day with the tracks and artists you love most.",
    },
  ],
  night: [
    {
      title: "Still up, {name}?",
      subtitle: "Smooth picks and personal favorites for the quiet late hours.",
    },
    {
      title: "Hello {name}, looking for midnight vibes?",
      subtitle: "Keep the night company with music tailored to your mood.",
    },
    {
      title: "Late-night soundtrack for you, {name}",
      subtitle: "Mellow tunes from your YouTube Music are ready to play.",
    },
  ],
};

function currentSlot(hour: number): TimeSlot {
  if (hour >= 4 && hour < 11) return "morning";
  if (hour >= 11 && hour < 15) return "midday";
  if (hour >= 15 && hour < 18) return "afternoon";
  if (hour >= 18 && hour < 22) return "evening";
  return "night";
}

export function getYtmGreeting(
  accountName: string,
  locale: Locale,
  variantSeed: number,
  now = new Date(),
): GreetingEntry {
  const slot = currentSlot(now.getHours());
  const pool = locale === "en" ? GREETINGS_EN[slot] : GREETINGS_ID[slot];
  const idx = Math.abs(variantSeed) % pool.length;
  const cleanName = accountName.trim() || "You";
  const chosen = pool[idx];
  return {
    title: chosen.title.replace(/\{name\}/g, cleanName),
    subtitle: chosen.subtitle.replace(/\{name\}/g, cleanName),
  };
}
