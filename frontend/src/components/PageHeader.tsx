interface PageHeaderProps {
  title: string;
  description: string;
}

export function PageHeader({ title, description }: PageHeaderProps) {
  return (
    <header className="page-heading">
      <h1>{title}</h1>
      {description && <p className="page-description">{description}</p>}
    </header>
  );
}
