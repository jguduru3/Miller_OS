import {
  ArchiveBoxIcon, ArrowDownOnSquareStackIcon, ArrowDownTrayIcon, ArrowRightCircleIcon, ArrowRightEndOnRectangleIcon, ArrowRightStartOnRectangleIcon,
  Bars3Icon, BeakerIcon, BellIcon, BuildingOffice2Icon, ChartBarIcon, CheckCircleIcon, ClockIcon, CubeIcon, DocumentCurrencyRupeeIcon,
  ExclamationCircleIcon, ExclamationTriangleIcon, HashtagIcon, HomeIcon, InboxStackIcon, MoonIcon, PlusIcon, ScaleIcon, SignalIcon,
  SquaresPlusIcon, SunIcon, TagIcon, TruckIcon, UserIcon, XCircleIcon, XMarkIcon, Square3Stack3DIcon, KeyIcon, ArrowUturnLeftIcon, LinkIcon, WrenchScrewdriverIcon, BoltIcon,
} from '@heroicons/react/24/solid';
import type { ComponentType, SVGProps } from 'react';

// Solid icons only (Heroicons v2, MIT), per the design system.
const ICONS = {
  home: HomeIcon, gate: BuildingOffice2Icon, purchase: DocumentCurrencyRupeeIcon, stock: CubeIcon, cmr: ArchiveBoxIcon, chart: ChartBarIcon,
  truck: TruckIcon, inbox: InboxStackIcon, clock: ClockIcon, warn: ExclamationCircleIcon, alert: ExclamationTriangleIcon, reject: XCircleIcon,
  scale: ScaleIcon, enter: ArrowRightEndOnRectangleIcon, flask: BeakerIcon, unload: ArrowDownOnSquareStackIcon, bill: DocumentCurrencyRupeeIcon,
  exit: ArrowRightStartOnRectangleIcon, hash: HashtagIcon, user: UserIcon, grid: SquaresPlusIcon, tag: TagIcon, go: ArrowRightCircleIcon,
  check: CheckCircleIcon, plus: PlusIcon, close: XMarkIcon, menu: Bars3Icon, moon: MoonIcon, sun: SunIcon, bell: BellIcon, download: ArrowDownTrayIcon,
  signal: SignalIcon, production: Square3Stack3DIcon, key: KeyIcon, undo: ArrowUturnLeftIcon, link: LinkIcon, wrench: WrenchScrewdriverIcon, bolt: BoltIcon,
} satisfies Record<string, ComponentType<SVGProps<SVGSVGElement>>>;

export type IconName = keyof typeof ICONS;

export function Icon({ name, size = 18, ...rest }: { name: IconName; size?: number } & SVGProps<SVGSVGElement>) {
  const C = ICONS[name];
  return <C width={size} height={size} aria-hidden="true" {...rest} />;
}
