"use client";

import Image from "next/image";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from "@/components/ui/dialog";

export function SignInDialog({
  open,
  onOpenChange,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const [authError, setAuthError] = useState("");
  const [busy, setBusy] = useState(false);

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        if (next) setAuthError("");
        onOpenChange(next);
      }}
    >
      <DialogContent className="auth-dialog">
        <Image width={44} height={44} src="/logo.svg" alt="" />
        <DialogHeader>
          <DialogTitle>Welcome to LogIt</DialogTitle>
          <DialogDescription>
            Sign in to track your habits and sync your progress with LogIt on Android.
          </DialogDescription>
        </DialogHeader>
        {authError && (
          <p role="alert" className="error">
            {authError}
          </p>
        )}
        <Button
          variant="default"
          disabled={busy}
          onClick={async () => {
            setBusy(true);
            setAuthError("");
            try {
              const [{ auth }, { GoogleAuthProvider, signInWithPopup }] = await Promise.all([
                import("@/lib/firebase-auth"),
                import("firebase/auth"),
              ]);
              await signInWithPopup(auth, new GoogleAuthProvider());
              onOpenChange(false);
            } catch (e) {
              setAuthError(
                (e as { code?: string }).code === "auth/popup-blocked"
                  ? "Allow pop-ups for LogIt, then try again."
                  : "Couldn’t finish signing in. Try again or explore the demo.",
              );
            } finally {
              setBusy(false);
            }
          }}
        >
          {busy ? "Signing in…" : "Continue with Google"}
        </Button>
      </DialogContent>
    </Dialog>
  );
}
