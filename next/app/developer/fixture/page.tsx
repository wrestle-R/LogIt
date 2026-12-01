import { notFound } from "next/navigation";
import { DeveloperFixture } from "@/components/developer/fixture";

export const metadata = { title: "Developer fixture · LogIt", robots: { index: false } };
export default function Page() {
  if (process.env.NODE_ENV === "production" || process.env.NEXT_PUBLIC_LOGIT_EMULATORS !== "1") notFound();
  return <DeveloperFixture />;
}
