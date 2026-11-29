// Paths mirror the Android navigation vector drawables.
const paths = {
  今天: "M12,8a4,4 0,1 1,0 8a4,4 0,1 1,0 -8z M12,2.5v2.5M12,19v2.5M2.5,12H5M19,12h2.5M5.3,5.3l1.8,1.8M16.9,16.9l1.8,1.8M5.3,18.7l1.8,-1.8M16.9,7.1l1.8,-1.8",
  日程: "M6.5,5h11a3,3 0,0 1,3 3v9.5a3,3 0,0 1,-3 3h-11a3,3 0,0 1,-3 -3V8a3,3 0,0 1,3 -3z M3.5,10h17M8,3v4M16,3v4",
  课程: "M12,6.5C9.6,4.5 6.1,4.2 3,5v13.1c3.1,-0.8 6.6,-0.4 9,1.6c2.4,-2 5.9,-2.4 9,-1.6V5c-3.1,-0.8 -6.6,-0.5 -9,1.5zM12,6.5v13.2",
  设置: "M4,7h9M17,7h3M4,17h3M11,17h9 M15,5a2,2 0,1 1,0 4a2,2 0,1 1,0 -4z M9,15a2,2 0,1 1,0 4a2,2 0,1 1,0 -4z",
} as const;
export type Page = keyof typeof paths;
export const pages = Object.keys(paths) as Page[];
export function Navigation({
  page,
  select,
}: {
  page: Page;
  select: (page: Page) => void;
}) {
  return (
    <nav className="rail" aria-label="主导航">
      <span className="shellMark" aria-hidden="true">
        <img src="./shell.png" alt="" />
      </span>
      {pages.map((name) => (
        <button
          type="button"
          key={name}
          aria-label={name}
          aria-current={name === page ? "page" : undefined}
          onClick={() => select(name)}
        >
          <span className="navIcon">
            <svg
              viewBox="0 0 24 24"
              width="24"
              height="24"
              aria-hidden="true"
              fill="none"
              stroke="currentColor"
              strokeWidth="1.8"
              strokeLinecap="round"
              strokeLinejoin="round"
            >
              <path d={paths[name]} />
            </svg>
          </span>
          {name}
        </button>
      ))}
    </nav>
  );
}
