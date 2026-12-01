"use client";

import { useEffect, useState, type ReactNode } from "react";
import type { User } from "firebase/auth";
import { Check, Copy } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from "@/components/ui/dialog";

export type Choice = { id: string; name: string };

export async function fetchOwner(user: User, path: string, data?: unknown) {
  const headers = { Authorization: "Bearer " + await user.getIdToken() };
  const response = await fetch(path, data === undefined ? { headers } : {
    method: "POST", headers: { ...headers, "Content-Type": "application/json" }, body: JSON.stringify(data),
  });
  if (!response.ok) {
    const issue = await response.json().catch(() => null);
    throw new Error(issue?.error ?? "LogIt could not complete the request");
  }
  return response;
}

export function useIdentity(demo = false) {
  const [user, setUser] = useState<User | null>();
  const [error, setError] = useState("");
  useEffect(() => {
    if (demo) return;
    let active = true;
    let cleanup: (() => void) | undefined;
    void import("@/lib/firebase").then(async ({ auth }) => {
      const { onAuthStateChanged } = await import("firebase/auth");
      if (active) cleanup = onAuthStateChanged(auth, setUser);
    }).catch(() => { if (active) setError("Firebase sign-in is unavailable."); });
    return () => { active = false; cleanup?.(); };
  }, [demo]);
  return { user, error };
}

export function useLogItTheme() {
  const [dark, setDark] = useState<boolean>();
  useEffect(() => { setDark(localStorage.getItem("logit-theme") !== "light"); }, []);
  useEffect(() => {
    if (dark === undefined) return;
    document.documentElement.classList.toggle("dark", dark);
  }, [dark]);
  return { dark: dark ?? false, toggle: () => {
    setDark(!dark);
    localStorage.setItem("logit-theme", dark ? "light" : "dark");
  } };
}

export function CheckOption({ checked, onChange, children, disabled }: {
  checked: boolean; onChange: (checked: boolean) => void; children: ReactNode; disabled?: boolean;
}) {
  return <label className="dev-check">
    <input type="checkbox" checked={checked} onChange={event => onChange(event.target.checked)} disabled={disabled} />
    <span>{children}</span>
  </label>;
}

export function ActivityChoices({ activities, selected, select, max = 20 }: {
  activities: Choice[]; selected: string[]; select: (ids: string[]) => void; max?: number;
}) {
  return activities.length ? <div className="dev-choices">{activities.map(activity =>
    <CheckOption key={activity.id} checked={selected.includes(activity.id)}
      disabled={!selected.includes(activity.id) && selected.length >= max}
      onChange={checked => select(checked ? [...selected, activity.id] : selected.filter(id => id !== activity.id))}>
      {activity.name}
    </CheckOption>,
  )}</div> : <p className="dev-muted">Add an activity on your dashboard first.</p>;
}

export function TextField({ label, value, onChange, placeholder, required = true, maxLength = 80 }: {
  label: string; value: string; onChange: (value: string) => void; placeholder?: string; required?: boolean; maxLength?: number;
}) {
  return <label className="dev-field"><span>{label}</span><Input value={value} maxLength={maxLength} onChange={event => onChange(event.target.value)}
    placeholder={placeholder} required={required} /></label>;
}

export function CopyValue({ label, value }: { label: string; value: string }) {
  const [feedback, setFeedback] = useState("");
  return <div className="dev-copy">
    <label className="dev-field"><span>{label}</span><Input readOnly value={value} onFocus={event => event.target.select()} /></label>
    <Button type="button" variant="outline" onClick={async () => {
      try { await navigator.clipboard.writeText(value); setFeedback("Copied"); }
      catch { setFeedback("Select the field to copy"); }
    }}>{feedback === "Copied" ? <Check /> : <Copy />}{feedback === "Copied" ? "Copied" : "Copy"}</Button>
    <span className="sr-only" role="status">{feedback}</span>
  </div>;
}

export function Empty({ children }: { children: ReactNode }) {
  return <p className="dev-empty">{children}</p>;
}

export function ConfirmAction({ label, title, description, onConfirm, disabled }: {
  label: string; title: string; description: string; onConfirm: () => void; disabled?: boolean;
}) {
  return <Dialog>
    <DialogTrigger asChild><Button type="button" size="sm" variant="outline" disabled={disabled}>{label}</Button></DialogTrigger>
    <DialogContent>
      <DialogHeader><DialogTitle>{title}</DialogTitle><DialogDescription>{description}</DialogDescription></DialogHeader>
      <DialogFooter>
        <DialogClose asChild><Button type="button" variant="outline">Cancel</Button></DialogClose>
        <DialogClose asChild><Button type="button" variant="destructive" onClick={onConfirm}>{label}</Button></DialogClose>
      </DialogFooter>
    </DialogContent>
  </Dialog>;
}
