interface PageHeaderProps {
  title: string;
  description: string;
}

export function PageHeader({ title, description }: PageHeaderProps) {
  return (
    <header className="page-heading">
      <p className="page-eyebrow">YOUR MONEY, IN FOCUS</p>
      <h1>{title}</h1>
      <p className="page-description">{description}</p>
    </header>
  );
}
