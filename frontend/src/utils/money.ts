interface DecimalParts {
  negative: boolean;
  integer: string;
  fraction: string;
}

function decimalParts(value: string): DecimalParts {
  const match = /^(-?)(\d+)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(value);
  if (!match) throw new Error("Invalid decimal amount.");

  const sign = match[1] === "-";
  const originalInteger = match[2];
  const fraction = match[3] ?? "";
  const exponent = Number(match[4] ?? "0");
  if (!Number.isSafeInteger(exponent) || Math.abs(exponent) > 40) {
    throw new Error("Decimal amount is outside the supported range.");
  }

  const digits = originalInteger + fraction;
  const point = originalInteger.length + exponent;
  const expandedInteger = point <= 0 ? "0" : point >= digits.length
    ? digits + "0".repeat(point - digits.length)
    : digits.slice(0, point);
  const expandedFraction = point <= 0
    ? "0".repeat(-point) + digits
    : point >= digits.length
      ? ""
      : digits.slice(point);
  const integer = expandedInteger.replace(/^0+(?=\d)/, "");
  const nonZero = /[1-9]/.test(integer + expandedFraction);
  return { negative: sign && nonZero, integer, fraction: expandedFraction };
}

export function formatMoney(amount: string, currency: string): string {
  const parts = decimalParts(amount);
  let fraction = parts.fraction.replace(/0+$/, "");
  if (fraction.length < 2) fraction = fraction.padEnd(2, "0");
  const integer = BigInt(parts.integer).toLocaleString("en-GH");
  const sign = parts.negative ? "−" : "";
  return `${currency} ${sign}${integer}.${fraction}`;
}

/** Adds two decimal strings exactly, to the 8 decimal places the ledger keeps. */
export function addMoney(first: string, second: string): string {
  const units = [first, second].reduce((total, amount) => {
    const parts = decimalParts(amount);
    const value = BigInt(parts.integer + parts.fraction.slice(0, 8).padEnd(8, "0"));
    return total + (parts.negative ? -value : value);
  }, 0n);
  const digits = (units < 0n ? -units : units).toString().padStart(9, "0");
  return `${units < 0n ? "-" : ""}${digits.slice(0, -8)}.${digits.slice(-8)}`;
}

export function subtractMoney(first: string, second: string): string {
  return addMoney(first, second.startsWith("-") ? second.slice(1) : `-${second}`);
}

/** Divides an amount that is not negative, rounded to 2 decimal places. */
export function divideMoney(amount: string, by: number): string {
  const parts = decimalParts(amount);
  const units = BigInt(parts.integer + parts.fraction.slice(0, 8).padEnd(8, "0"));
  const step = BigInt(by) * 1_000_000n;
  const digits = ((units + step / 2n) / step).toString().padStart(3, "0");
  return `${digits.slice(0, -2)}.${digits.slice(-2)}`;
}

/** The exact amount with at least 2 decimal places and no separators, for spreadsheets. */
export function plainAmount(amount: string): string {
  const parts = decimalParts(amount);
  return `${parts.negative ? "-" : ""}${parts.integer}.${parts.fraction.replace(/0+$/, "").padEnd(2, "0")}`;
}

export function isZeroMoney(amount: string): boolean {
  const parts = decimalParts(amount);
  return !/[1-9]/.test(parts.integer + parts.fraction);
}

export function validOpeningBalance(amount: string): boolean {
  return /^-?(?:0|[1-9]\d{0,15})(?:\.\d{1,8})?$/.test(amount);
}

export function validTransactionAmount(amount: string): boolean {
  return validOpeningBalance(amount) && !amount.startsWith("-") && !isZeroMoney(amount);
}

export function withinPasswordByteLimit(password: string): boolean {
  return new TextEncoder().encode(password).length <= 72;
}
