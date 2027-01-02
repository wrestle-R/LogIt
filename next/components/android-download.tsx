"use client";

import { useState } from "react";
import { Download } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Tooltip,
  TooltipContent,
  TooltipTrigger,
} from "@/components/ui/tooltip";

type DownloadDialog = typeof import("./android-download-dialog").AndroidDownloadDialog;

export function AndroidDownload({ showLabel = false }: { showLabel?: boolean }) {
  const [Dialog, setDialog] = useState<DownloadDialog>();
  const [open, setOpen] = useState(false);
  const [failed, setFailed] = useState(false);

  function load(activate = false) {
    if (activate) {
      setOpen(true);
      setFailed(false);
    } else {
      const connection = (navigator as Navigator & { connection?: { saveData?: boolean } }).connection;
      if (connection?.saveData) return;
    }
    if (!Dialog) {
      void import("./android-download-dialog").then(
        (module) => setDialog(() => module.AndroidDownloadDialog),
        () => { if (activate) setFailed(true); },
      );
    }
  }

  return (
    <>
      <Tooltip>
        <TooltipTrigger asChild>
          <Button
            variant="ghost"
            size={showLabel ? "default" : "icon"}
            aria-label="Download Android app"
            onPointerEnter={() => load()}
            onFocus={() => load()}
            onClick={() => load(true)}
          >
            <Download />{showLabel && <span>Android app</span>}
          </Button>
        </TooltipTrigger>
        <TooltipContent>Download Android app</TooltipContent>
      </Tooltip>
      {open && Dialog && <Dialog open onOpenChange={setOpen} />}
      {open && !Dialog && failed && (
        <span role="alert">Couldn’t load download options. <button onClick={() => load(true)}>Try again</button></span>
      )}
    </>
  );
}
