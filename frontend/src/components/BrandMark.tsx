/** The FW logo: a gray F covering the left half of a green W, on a black coin. Keep public/favicon.svg in step. */
export function BrandMark() {
  return (
    <svg aria-hidden="true" className="brand-mark" viewBox="1.3 2.4 47 47">
      <path
        d="M9.8 15.4H17L19.2 29.5 22 15.4h7.2L32 31l2.4-15.6h7L36.2 36.4h-6.8L25.6 22l-3.8 14.4H15Z"
        fill="#c5ff45"
      />
      <path
        d="M8.2 15.4h13.4v4.6h-6.8v3.8H21v4.6h-6.2v8H8.2Z"
        fill="#bdbdbd"
        paintOrder="stroke"
        stroke="#050505"
        strokeWidth="4"
      />
    </svg>
  );
}
