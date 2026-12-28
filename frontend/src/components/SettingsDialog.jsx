import { useEffect, useId, useRef, useState } from "react";
import { X } from "lucide-react";
import { readError } from "../hooks/useResource";

export default function SettingsDialog({ title, close, submit, action, danger, children }) {
  const ref = useRef(null);
  const titleId = useId();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const dialog = ref.current;
    dialog.showModal();
    return () => dialog.close();
  }, []);

  async function save(event) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      await submit(Object.fromEntries(new FormData(event.currentTarget)));
      close();
    } catch (failure) {
      const status = failure.response?.status;
      setError(status === 400 ? "Check the values and try again."
        : status === 409 ? "This conflicts with an existing record. Check the details and try again."
        : readError(failure));
      setBusy(false);
    }
  }

  return <dialog ref={ref} aria-labelledby={titleId} onCancel={event => {
    event.preventDefault();
    if (!busy) close();
  }}>
    <header><h2 id={titleId}>{title}</h2>
      <button aria-label="Close dialog" disabled={busy} onClick={close}><X size={17} /></button>
    </header>
    {submit ? <form onSubmit={save}>
      <fieldset disabled={busy}>{children}</fieldset>
      {error && <p role="alert">{error}</p>}
      <footer>
        <button type="button" disabled={busy} onClick={close}>Cancel</button>
        <button type="submit" disabled={busy} className={danger ? "destructive" : "primary"}>
          {busy ? "Saving…" : action}
        </button>
      </footer>
    </form> : children}
  </dialog>;
}
