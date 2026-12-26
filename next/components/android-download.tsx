"use client";

import dynamic from "next/dynamic";
import { useState } from "react";
import { Download } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Tooltip,
  TooltipContent,
  TooltipTrigger,
} from "@/components/ui/tooltip";

const AndroidDownloadDialog = dynamic(
  () => import("./android-download-dialog").then((m) => ({ default: m.AndroidDownloadDialog })),
  { ssr: false },
);

export function AndroidDownload() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Tooltip>
        <TooltipTrigger asChild>
          <Button
            variant="ghost"
            size="icon"
            aria-label="Download Android app"
            onClick={() => setOpen(true)}
          >
            <Download />
          </Button>
        </TooltipTrigger>
        <TooltipContent>Download Android app</TooltipContent>
      </Tooltip>
      {open && <AndroidDownloadDialog open={open} onOpenChange={setOpen} />}
    </>
  );
}
