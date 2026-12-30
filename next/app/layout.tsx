import type { Metadata } from "next";
import "./globals.css";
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
    <html lang="en">
      <body>{children}</body>
    </html>
  );
}
