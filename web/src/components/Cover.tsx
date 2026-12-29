import { useEffect, useState, type CSSProperties } from 'react';
import { Film, Headphones, Music2, Tv } from 'lucide-react';
import { imageUrl } from '../api';
import { hashCode } from '../lib/format';
import type { LibraryType } from '../types';

interface CoverProps {
  image?: string | null;
  library?: LibraryType | string;
  title?: string;
  variant?: 'folder' | 'video' | 'audio';
  className?: string;
}

const PALETTES: Record<string, [string, string][]> = {
  movies: [
    ['#4F5BD5', '#7A5BE0'],
    ['#3C48BE', '#6A74EC'],
    ['#5A4AD4', '#8E63E8'],
    ['#3742B4', '#5C69DE'],
  ],
  series: [
    ['#3E4BC8', '#7868EE'],
    ['#4B57D8', '#6F7BF0'],
    ['#3440B0', '#5A67DC'],
    ['#5348CE', '#8070EA'],
  ],
  audiobooks: [
    ['#4A4FC9', '#8A6BE4'],
    ['#433FB6', '#6F63DE'],
    ['#5550D2', '#9373E6'],
    ['#3A3DAD', '#655FE0'],
  ],
};

function paletteFor(library: string | undefined, title: string): [string, string] {
  const list = PALETTES[library || ''] || PALETTES.movies;
  return list[hashCode(title || 'vega') % list.length];
}

function FallbackIcon({ library, variant }: { library?: string; variant: CoverProps['variant'] }) {
  if (variant === 'video') return <Film strokeWidth={1.5} />;
  if (variant === 'audio') return <Music2 strokeWidth={1.5} />;
  if (library === 'audiobooks') return <Headphones strokeWidth={1.5} />;
  if (library === 'series') return <Tv strokeWidth={1.5} />;
  return <Film strokeWidth={1.5} />;
}

/** Cover image with a deterministic indigo default cover when no artwork exists. */
export default function Cover({ image, library, title = '', variant = 'folder', className = '' }: CoverProps) {
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    setFailed(false);
  }, [image]);
  const url = imageUrl(image);
  const [a, b] = paletteFor(library, title);
  const style: CSSProperties = {
    background: `radial-gradient(120% 95% at 86% 6%, rgba(240,182,92,.42), transparent 56%), linear-gradient(148deg, ${a}, ${b})`,
  };
  if (url && !failed) {
    return (
      <div className={`cover ${className}`}>
        <img src={url} alt="" loading="lazy" decoding="async" draggable={false} onError={() => setFailed(true)} />
      </div>
    );
  }
  return (
    <div className={`cover cover-fallback ${className}`} style={style} aria-hidden="true">
      <span className="cover-glyph">
        <FallbackIcon library={library} variant={variant} />
      </span>
    </div>
  );
}
