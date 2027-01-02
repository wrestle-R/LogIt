import localFont from "next/font/local";
import type { Metadata } from "next";
import "./globals.css";
import "@/lib/theme-switch/switch.css";
import "@/lib/theme-switch/transition.css";

const sans = localFont({ src: "./fonts/dm-sans.woff2", weight: "100 1000", variable: "--font-dm" });
const serif = localFont({ src: "./fonts/lora-italic.woff2", weight: "400 700", style: "italic", variable: "--font-lora" });

export const metadata: Metadata = {
  openGraph: {
    type: "website",
    siteName: "LogIt",
    title: "LogIt",
    description: "Track daily habits, spot patterns in your activity and look back at your progress.",
    images: [{
      url: "https://log-it-rdp.vercel.app/share.png",
      width: 1200,
      height: 630,
      alt: "LogIt · Daily habits and progress",
    }],
  },
  twitter: { card: "summary_large_image" },
  title: "LogIt",
  description: "A little progress, every day.",
};
export default function RootLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  return (
    <html lang="en" className="dark" suppressHydrationWarning>
      <head>
        <script dangerouslySetInnerHTML={{ __html:
          'try{document.documentElement.classList.toggle("dark",localStorage.getItem("logit-theme")!=="light")}catch{}'
        }} />
      </head>
      <body className={`${sans.variable} ${serif.variable}`}>{children}</body>
    </html>
  );
}
