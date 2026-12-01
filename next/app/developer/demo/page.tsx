import { notFound } from "next/navigation";
import Workspace from "@/components/developer/workspace";
export const metadata = { title: "Developer tools demo · LogIt", robots: { index: false } };
export default function DemoPage() {
  if (process.env.NODE_ENV === "production") notFound();
  return <Workspace demo />;
}
