import React from 'react';
import {LayoutContent} from '@jahia/moonstone';
import './layout.css';

// Moonstone 2.21 types the content slot as the HTML attribute content too, a string.
type LayoutProps = Omit<React.ComponentProps<typeof LayoutContent>, 'content'> & {content: React.ReactNode};
const TypedLayoutContent = LayoutContent as React.ComponentType<LayoutProps>;

/**
 * The layout of the Results page of the accordion, as of jContent's own screens: a header, then the content on a gray
 * background. A wide table stays inside the route (layout.css).
 */
export const Layout = ({className, ...props}: LayoutProps) => (
    <TypedLayoutContent className={className ? `fmdbLayout ${className}` : 'fmdbLayout'} {...props}/>
);
