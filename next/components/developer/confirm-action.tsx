"use client";

import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from "@/components/ui/dialog";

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
