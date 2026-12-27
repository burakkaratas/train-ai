import type * as React from "react";
import { useEffect, useId, useRef } from "react";
import { Button } from "./button.tsx";

export interface ConfirmDialogProps {
  open: boolean;
  title: string;
  confirmLabel: string;
  cancelLabel: string;
  pending?: boolean;
  onConfirm: () => void;
  onClose: () => void;
  children: React.ReactNode;
}

/**
 * Geri alınamayan işlemin onayı. Yerleşik `<dialog>` + `showModal()`: odak tuzağı, Escape ve arka planın etkisizliği
 * tarayıcıdan gelir. İlk odak vazgeçme düğmesinde: Enter'a alışkanlıkla basmak işlemi başlatmaz.
 */
export function ConfirmDialog({
  open,
  title,
  confirmLabel,
  cancelLabel,
  pending = false,
  onConfirm,
  onClose,
  children,
}: ConfirmDialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => {
    const dialog = ref.current;
    if (open && dialog && !dialog.open) {
      dialog.showModal();
    } else if (!open && dialog?.open) {
      dialog.close();
    }
  }, [open]);
  return (
    <dialog
      ref={ref}
      aria-labelledby={id}
      onClose={onClose}
      className="m-auto w-full max-w-md rounded-lg border border-border bg-card p-6 text-card-foreground backdrop:bg-black/50"
    >
      <h2 id={id} className="text-lg font-semibold">
        {title}
      </h2>
      <div className="mt-2 flex flex-col gap-2 text-sm">{children}</div>
      <div className="mt-6 flex justify-end gap-2">
        <Button type="button" variant="outline" onClick={() => ref.current?.close()}>
          {cancelLabel}
        </Button>
        <Button type="button" variant="destructive" disabled={pending} onClick={onConfirm}>
          {confirmLabel}
        </Button>
      </div>
    </dialog>
  );
}
