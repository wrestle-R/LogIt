"use client";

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
        <DialogHeader>
          <DialogTitle>Welcome to LogIt</DialogTitle>
          <DialogDescription>
            Sign in to start tracking your habits
          </DialogDescription>
        </DialogHeader>
        {authError && (
          <p role="alert" className="error">
            {authError}
          </p>
        )}
        <Button
          variant="outline"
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
                e instanceof Error
                  ? e.message
                  : "Sign-in failed. Please try again.",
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
