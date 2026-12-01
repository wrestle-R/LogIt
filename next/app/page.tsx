import Script from "next/script";
import Dashboard from "./dashboard";
export default function Home() {
  const fixture = process.env.NODE_ENV !== "production" && process.env.NEXT_PUBLIC_LOGIT_EMULATORS === "1";
  return <><Dashboard />{!fixture && <Script src="https://admin-rdp.vercel.app/tracker.js" strategy="afterInteractive" />}</>;
}
