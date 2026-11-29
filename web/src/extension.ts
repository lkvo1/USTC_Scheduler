const extensionId = "jbclnpncfbbkhejmiiplkdojjblijnkg";
type Runtime = {
  lastError?: { message: string };
  sendMessage(
    id: string,
    msg: object,
    callback: (result?: { value?: unknown; error?: string }) => void,
  ): void;
  connect(
    id: string,
    options: { name: string },
  ): {
    onMessage: { addListener(fn: (message: string) => void): void };
    onDisconnect: { addListener(fn: () => void): void };
    disconnect(): void;
  };
};
function runtime() {
  return (window as Window & { chrome?: { runtime?: Runtime } }).chrome
    ?.runtime;
}
export class MissingExtension extends Error {
  constructor() {
    super("请先安装云盘扩展，并刷新网页。");
  }
}
export function request<T>(message: object): Promise<T> {
  return new Promise((resolve, reject) => {
    const api = runtime();
    if (!api?.sendMessage) {
      reject(new MissingExtension());
      return;
    }
    api.sendMessage(extensionId, message, (result) => {
      if (api.lastError || !result) reject(new MissingExtension());
      else if (result.error) reject(Error(result.error));
      else resolve(result.value as T);
    });
  });
}
export function watch(change: (message: string) => void) {
  const api = runtime();
  if (!api?.connect) return () => {};
  const port = api.connect(extensionId, { name: "workspace" });
  port.onMessage.addListener(change);
  port.onDisconnect.addListener(() => {
    void api.lastError;
  });
  return () => port.disconnect();
}
